package io.luna.game.persistence;

import io.luna.game.model.World;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.attr.Attribute;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A {@link GameSerializer} implementation that stores persistent player data in an {@code SQL} database.
 *
 * @author lare96
 */
public final class SqlGameSerializer extends GameSerializer {

    /**
     * Creates a new {@link SqlGameSerializer}.
     */
    public SqlGameSerializer() throws SQLException {
    }

    @Override
    protected boolean hasProtectedBankPins(World world) throws IOException {
        try (var connection = world.getConnectionPool().take();
             var query = connection.prepareStatement("""
                     SELECT 1 FROM main
                     WHERE JSON_UNQUOTE(JSON_EXTRACT(json_data, ?)) LIKE ?
                        OR JSON_UNQUOTE(JSON_EXTRACT(json_data, ?)) LIKE ?
                     LIMIT 1
                     """)) {
            query.setString(1, "$.attributes.\"" + BankPinCredential.ACTIVE + "\"");
            query.setString(2, BankPinCredential.VERSION + "%");
            query.setString(3, "$.attributes.\"" + BankPinCredential.PENDING + "\"");
            query.setString(4, BankPinCredential.VERSION + "%");
            try (var results = query.executeQuery()) {
                return results.next();
            }
        } catch (SQLException e) {
            throw new IOException("Could not check saved bank PINs in the game database.", e);
        }
    }

    @Override
    protected boolean hasIpHashes(World world) throws IOException {
        try (var connection = world.getConnectionPool().take();
             var query = connection.prepareStatement("""
                     SELECT 1 FROM main WHERE JSON_CONTAINS_PATH(json_data, 'one', '$.last_ip_hash', '$.lastIpHash') LIMIT 1
                     """);
             var results = query.executeQuery()) {
            return results.next();
        } catch (SQLException e) {
            throw new IOException("Could not check saved IP hashes in the game database.", e);
        }
    }

    @Override
    void migrateIpAddresses(World world, IpAddressHash hasher) throws IOException {
        try (var connection = world.getConnectionPool().take()) {
            connection.setAutoCommit(false);
            try (var query = connection.prepareStatement("""
                    SELECT id,
                        JSON_CONTAINS_PATH(json_data, 'one', '$.last_ip', '$.lastIp', '$.lastIpHash') AS needs_migration,
                        COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(json_data, '$.last_ip')), 'null'),
                            JSON_UNQUOTE(JSON_EXTRACT(json_data, '$.lastIp'))) AS legacy_ip,
                        NULLIF(JSON_UNQUOTE(JSON_EXTRACT(json_data, '$.last_ip_hash')), 'null') AS ip_hash,
                        NULLIF(JSON_UNQUOTE(JSON_EXTRACT(json_data, '$.lastIpHash')), 'null') AS alternate_hash
                    FROM main WHERE JSON_CONTAINS_PATH(json_data, 'one', '$.last_ip', '$.lastIp',
                        '$.last_ip_hash', '$.lastIpHash') FOR UPDATE
                    """);
                 var update = connection.prepareStatement("""
                    UPDATE main SET json_data = CASE
                        WHEN ? IS NULL THEN JSON_REMOVE(json_data, '$.last_ip', '$.lastIp', '$.lastIpHash')
                        ELSE JSON_SET(JSON_REMOVE(json_data, '$.last_ip', '$.lastIp', '$.lastIpHash'),
                            '$.last_ip_hash', ?) END
                    WHERE id = ?
                    """);
                 var results = query.executeQuery()) {
                while (results.next()) {
                    String hash = results.getString("ip_hash");
                    if (hash != null) {
                        hasher.verify(hash);
                    }
                    String alternate = results.getString("alternate_hash");
                    if (alternate != null) {
                        hasher.verify(alternate);
                    }
                    if (results.getBoolean("needs_migration")) {
                        if (hash == null) {
                            hash = alternate != null ? alternate : hasher.hash(results.getString("legacy_ip"));
                        }
                        update.setString(1, hash);
                        update.setString(2, hash);
                        update.setInt(3, results.getInt("id"));
                        update.addBatch();
                    }
                }
                update.executeBatch();
                connection.commit();
            } catch (SQLException | IOException | RuntimeException e) {
                rollbackAfterFailure(connection, e);
                throw e;
            }
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            throw new IOException("Could not migrate saved IP addresses in the game database.", e);
        }
    }

    @Override
    public PlayerData loadPlayer(World world, String username) {
        PlayerData data = null;
        try (var connection = world.getConnectionPool().take();
             var loadData = connection.prepareStatement("SELECT id, bot, json_data FROM main WHERE username = ?;")) {
            loadData.setString(1, username);

            try (var results = loadData.executeQuery()) {
                if (results.next()) {
                    String jsonData = results.getString("json_data");
                    data = Attribute.getGsonInstance().fromJson(jsonData, PlayerData.class);
                    data.isBot = results.getBoolean("bot");
                    data.databaseId = results.getInt("id");
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(username + "'s data could not be loaded.", e);
        }
        return data;
    }

    @Override
    public void savePlayer(World world, String username, PlayerData data) {
        int previousDatabaseId = data.databaseId;
        try (var connection = world.getConnectionPool().take()) {
            connection.setAutoCommit(false);
            try {
                if (data.databaseId == -1) {
                    // A preceding snapshot may have created the account after this snapshot was taken.
                    try (var findId = connection.prepareStatement("SELECT id FROM main WHERE username = ?;")) {
                        findId.setString(1, username);
                        try (var results = findId.executeQuery()) {
                            if (results.next()) {
                                data.databaseId = results.getInt("id");
                            }
                        }
                    }
                }
                if (data.databaseId == -1) {
                    saveNewPlayer(connection, username, data);
                } else {
                    saveExistingPlayer(connection, data);
                }
                connection.commit();
            } catch (Exception failure) {
                rollbackAfterFailure(connection, failure);
                throw failure;
            }
            connection.setAutoCommit(true);
        } catch (Exception e) {
            data.databaseId = previousDatabaseId;
            throw new RuntimeException(username + "'s data could not be saved.", e);
        }
    }

    @Override
    public boolean deletePlayer(World world, String username) {
        try (Connection connection = world.getConnectionPool().take();
             PreparedStatement databaseId = connection.prepareStatement("SELECT id FROM main WHERE username = ?;");
             PreparedStatement mainData = connection.prepareStatement("DELETE FROM main WHERE username = ?;");
             PreparedStatement skillsData = connection.prepareStatement("DELETE FROM skills WHERE id = ?;")) {

            int id = -1;
            databaseId.setString(1, username);
            try (var results = databaseId.executeQuery()) {
                if (results.next()) {
                    id = results.getInt("id");
                }
            }
            if (id == -1) {
                return false;
            }

            connection.setAutoCommit(false);
            try {
                mainData.setString(1, username);
                if (mainData.executeUpdate() < 1) {
                    connection.rollback();
                    return false;
                }
                skillsData.setInt(1, id);
                if (skillsData.executeUpdate() < 1) {
                    connection.rollback();
                    return false;
                }
                connection.commit();
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (Exception e) {
            throw new RuntimeException("Could not delete record for " + username + ".", e);
        }
        return true;
    }

    /**
     * Saves a new player to the database.
     *
     * @param connection The connection.
     * @param username The username.
     * @param data The player's data.
     * @throws SQLException If any errors occur.
     */
    private void saveNewPlayer(Connection connection, String username, PlayerData data) throws SQLException {
        try (var insertPlayer = connection.prepareStatement("INSERT INTO main (username, password, bot, rights, json_data) VALUES (?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
             var insertSkills = connection.prepareStatement("INSERT INTO skills (id,attack_xp,attack_level,defence_xp,defence_level,strength_xp,strength_level,hitpoints_xp,hitpoints_level," +
                     "ranged_xp,ranged_level,prayer_xp,prayer_level,magic_xp,magic_level,cooking_xp,cooking_level,woodcutting_xp,woodcutting_level,fletching_xp,fletching_level,fishing_xp,fishing_level," +
                     "firemaking_xp,firemaking_level,crafting_xp,crafting_level,smithing_xp,smithing_level,mining_xp,mining_level,herblore_xp,herblore_level,agility_xp,agility_level,thieving_xp,thieving_level," +
                     "slayer_xp,slayer_level,farming_xp,farming_level,runecrafting_xp,runecrafting_level,total_level) " +
                     "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,?, ?, ?, ?, ?, ?, ?, ?, ?, ?,?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
             var updateJsonData = connection.prepareStatement("UPDATE main SET json_data = ? WHERE id = ?;")) {
            // Insert player data to the main table.
            insertPlayer.setString(1, username);
            insertPlayer.setString(2, data.password);
            insertPlayer.setBoolean(3, data.isBot);
            insertPlayer.setString(4, data.rights.name());
            insertPlayer.setString(5, "[]");
            if (insertPlayer.executeUpdate() < 1) {
                throw new SQLException("The player row was not inserted.");
            }

            // Get database ID.
            int databaseId = -1;
            try (var results = insertPlayer.getGeneratedKeys()) {
                if (results.next()) {
                    databaseId = results.getInt(1);
                }
            }
            if (databaseId == -1) {
                throw new SQLException("The player insert returned no row ID.");
            }

            // Insert player data to the skills table.
            insertSkills.setInt(1, databaseId);
            addSkillParameters(2, data.skills, insertSkills);
            if (insertSkills.executeUpdate() < 1) {
                throw new SQLException("The player skill row was not inserted.");
            }

            // Update json data with database ID.
            data.databaseId = databaseId;
            updateJsonData.setString(1, Attribute.getGsonInstance().toJson(data));
            updateJsonData.setInt(2, databaseId);
            if (updateJsonData.executeUpdate() < 1) {
                throw new SQLException("The player snapshot was not initialized.");
            }
        }
    }

    /**
     * Saves an existing player to the database.
     *
     * @param connection The connection.
     * @param data The player's data.
     * @throws SQLException If any errors occur.
     */
    private void saveExistingPlayer(Connection connection, PlayerData data) throws SQLException {
        try (var updatePlayer = connection.prepareStatement("UPDATE main SET password = ?, rights = ?, json_data = ? WHERE id = ?;", Statement.RETURN_GENERATED_KEYS);
             var updateSkills = connection.prepareStatement("UPDATE skills SET attack_xp = ?,attack_level = ?,defence_xp = ?,defence_level = ?,strength_xp = ?,strength_level = ?,hitpoints_xp = ?,hitpoints_level = ?," +
                     "ranged_xp = ?,ranged_level = ?,prayer_xp = ?,prayer_level = ?,magic_xp = ?,magic_level = ?,cooking_xp = ?,cooking_level = ?,woodcutting_xp = ?,woodcutting_level = ?,fletching_xp = ?,fletching_level = ?,fishing_xp = ?,fishing_level = ?," +
                     "firemaking_xp = ?,firemaking_level = ?,crafting_xp = ?,crafting_level = ?,smithing_xp = ?,smithing_level = ?,mining_xp = ?,mining_level = ?,herblore_xp = ?,herblore_level = ?,agility_xp = ?,agility_level = ?,thieving_xp = ?,thieving_level = ?," +
                     "slayer_xp = ?,slayer_level = ?,farming_xp = ?,farming_level = ?,runecrafting_xp = ?,runecrafting_level = ?,total_level = ? WHERE id = ?;")) {

            // Update player data in the main table.
            updatePlayer.setString(1, data.password);
            updatePlayer.setString(2, data.rights.name());
            updatePlayer.setString(3, Attribute.getGsonInstance().toJson(data));
            updatePlayer.setInt(4, data.databaseId);
            if (updatePlayer.executeUpdate() < 1) {
                throw new SQLException("The player snapshot was not updated.");
            }

            // Update player data in the skills table.
            int index = addSkillParameters(1, data.skills, updateSkills);
            updateSkills.setInt(index, data.databaseId);
            if (updateSkills.executeUpdate() < 1) {
                throw new SQLException("The player skill row was not updated.");
            }
        }
    }

    /**
     * Resolves a failed save before changing autocommit, or discards the connection if rollback fails.
     */
    private static void rollbackAfterFailure(Connection connection, Exception failure) {
        try {
            connection.rollback();
            connection.setAutoCommit(true);
        } catch (Exception cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
            try {
                connection.abort(Runnable::run);
            } catch (Exception abortFailure) {
                failure.addSuppressed(abortFailure);
            }
        }
    }

    /**
     * Prepares parameters for the SQL statements that loop through skills.
     *
     * @param index The starting index.
     * @param skills The skills.
     * @param statement The SQL statement instance.
     * @return The new index.
     * @throws SQLException If any errors occur.
     */
    private int addSkillParameters(int index, Skill[] skills, PreparedStatement statement) throws SQLException {
        int totalLevel = 0;
        for (var skill : skills) {
            int level = skill.getStaticLevel();
            statement.setDouble(index++, skill.getExperience());
            statement.setInt(index++, level);
            totalLevel += level;
        }
        statement.setInt(index++, totalLevel);
        return index;
    }
}
