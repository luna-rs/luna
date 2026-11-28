package io.luna.game.persistence;

import io.luna.game.model.World;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.attr.Attribute;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Exercises credential durability, account save ordering and both serializer formats with local fixtures.
 *
 * @author lare96
 */
final class PasswordChangePersistenceTest {
    private static final String USERNAME = "pwtest";
    @TempDir Path folder;
    private final List<PersistenceService> services = new ArrayList<>();

    @AfterEach
    void stopWorkers() throws Exception {
        var worker = PersistenceService.class.getDeclaredField("worker");
        worker.setAccessible(true);
        for (var service : services) {
            ((ExecutorService) worker.get(service)).shutdownNow();
        }
    }

    @Test
    void legacyJsonRestartsWithThePasswordAndCooldownSavedTogether() throws Exception {
        var file = folder.resolve("account.json");
        JsonGameSerializer.writeAtomically(file, "{\"password\":\"old-hash\",\"databaseId\":1}");
        var serializer = new JsonFixture(file);
        var service = service(serializer);
        assertEquals(0, service.loadSavedPlayer(USERNAME).lastPasswordChangeAt);
        long changedAt = service.savePasswordChange(snapshot("old-hash", 0), "new-hash").join();
        PlayerData reloaded = service(serializer).loadSavedPlayer(USERNAME);
        assertEquals("new-hash", reloaded.password);
        assertEquals(changedAt, reloaded.lastPasswordChangeAt);
        assertTrue(PlayerCredentials.passwordChangeWaitMillis(reloaded.lastPasswordChangeAt,
                System.currentTimeMillis()) > 0);
    }

    @Test
    void laterLogoutSnapshotCannotUndoTheSavedPasswordOrLoseItsOwnState() {
        var serializer = new JsonFixture(folder.resolve("account.json"));
        var service = service(serializer);
        var change = snapshot("old-hash", 0);
        var logout = snapshot("old-hash", 0);
        logout.weight = 42.0;
        long changedAt = service.savePasswordChange(change, "new-hash").join();
        assertTrue(service.write(USERNAME, logout));
        var stored = serializer.loadPlayer(null, USERNAME);
        assertEquals("new-hash", stored.password);
        assertEquals(changedAt, stored.lastPasswordChangeAt);
        assertEquals(42.0, stored.weight);
    }

    @Test
    void updateUsesLatestDurableGameplayWhenACurrentSnapshotAlreadyWon() {
        var serializer = new JsonFixture(folder.resolve("account.json"));
        var service = service(serializer);
        var change = snapshot("old-hash", 0);
        var ordinary = snapshot("old-hash", 0);
        ordinary.weight = 77.0;
        assertTrue(service.write(USERNAME, ordinary));
        long changedAt = service.savePasswordChange(change, "new-hash").join();
        var stored = serializer.loadPlayer(null, USERNAME);
        assertEquals(77.0, stored.weight);
        assertEquals("new-hash", stored.password);
        assertEquals(changedAt, stored.lastPasswordChangeAt);
    }

    @Test
    void ambiguousCommitIsReconciledBeforeTheNextLogoutWrite() {
        var serializer = new JsonFixture(folder.resolve("account.json"));
        var service = service(serializer);
        var older = snapshot("old-hash", 0);
        var change = snapshot("old-hash", 0);
        var logout = snapshot("old-hash", 0);
        serializer.commitAndThrow = true;
        serializer.failedReads = 2;

        assertThrows(CompletionException.class, () -> service.savePasswordChange(change, "new-hash").join());
        assertThrows(IllegalStateException.class, () -> service.write(USERNAME, logout));
        assertFalse(service.write(USERNAME, older));
        assertTrue(service.write(USERNAME, logout));
        var stored = serializer.loadPlayer(null, USERNAME);
        assertEquals("new-hash", stored.password);
        assertTrue(stored.lastPasswordChangeAt > 0);
    }

    @Test
    void failedWriteDoesNotChangeThePreviouslySavedCredential() {
        var serializer = new JsonFixture(folder.resolve("account.json"));
        var service = service(serializer);
        assertTrue(service.write(USERNAME, snapshot("old-hash", 0)));
        serializer.failBeforeCommit = true;
        assertThrows(CompletionException.class, () ->
                service.savePasswordChange(snapshot("old-hash", 0), "new-hash").join());
        var stored = serializer.loadPlayer(null, USERNAME);
        assertEquals("old-hash", stored.password);
        assertEquals(0, stored.lastPasswordChangeAt);
    }

    @Test
    void sqlRollsBackIfTheSecondRowWasNotWritten() throws Exception {
        var sql = new SqlGameSerializer();
        var world = mock(World.class, RETURNS_DEEP_STUBS);
        var connection = mock(Connection.class);
        var update = mock(PreparedStatement.class);
        var skills = mock(PreparedStatement.class);
        when(world.getConnectionPool().take()).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE main SET"), eq(Statement.RETURN_GENERATED_KEYS)))
                .thenReturn(update);
        when(connection.prepareStatement(startsWith("UPDATE skills SET"))).thenReturn(skills);
        when(update.executeUpdate()).thenReturn(1);
        when(skills.executeUpdate()).thenReturn(0);

        assertThrows(RuntimeException.class, () -> sql.savePlayer(world, USERNAME, snapshot("new-hash", 1)));
        verify(connection, never()).commit();
        var order = inOrder(connection);
        order.verify(connection).rollback();
        order.verify(connection).setAutoCommit(true);
    }

    @Test
    void sqlBindsTheNewHashAndCooldownInTheCommittedRowAndReloadsBoth() throws Exception {
        var sql = new SqlGameSerializer();
        var world = mock(World.class, RETURNS_DEEP_STUBS);
        var connection = mock(Connection.class);
        var update = mock(PreparedStatement.class);
        var skills = mock(PreparedStatement.class);
        var read = mock(PreparedStatement.class);
        var row = mock(ResultSet.class);
        when(world.getConnectionPool().take()).thenReturn(connection);
        when(connection.prepareStatement(startsWith("UPDATE main SET"), eq(Statement.RETURN_GENERATED_KEYS)))
                .thenReturn(update);
        when(connection.prepareStatement(startsWith("UPDATE skills SET"))).thenReturn(skills);
        when(connection.prepareStatement(startsWith("SELECT id, bot, json_data"))).thenReturn(read);
        when(update.executeUpdate()).thenReturn(1);
        when(skills.executeUpdate()).thenReturn(1);
        when(read.executeQuery()).thenReturn(row);
        when(row.next()).thenReturn(true);
        when(row.getInt("id")).thenReturn(1);
        when(world.getSerializerManager().getSerializer()).thenReturn(sql);
        var service = service(world);
        long changedAt = service.savePasswordChange(snapshot("old-hash", 0), "new-hash").join();
        var json = ArgumentCaptor.forClass(String.class);
        verify(update).setString(1, "new-hash");
        verify(update).setString(eq(3), json.capture());
        verify(connection).commit();
        when(row.getString("json_data")).thenReturn(json.getValue());
        var saved = service.loadSavedPlayer(USERNAME);
        assertEquals("new-hash", saved.password);
        assertEquals(changedAt, saved.lastPasswordChangeAt);
    }

    private PersistenceService service(GameSerializer serializer) {
        var world = mock(World.class, RETURNS_DEEP_STUBS);
        when(world.getSerializerManager().getSerializer()).thenReturn(serializer);
        return service(world);
    }

    private PersistenceService service(World world) {
        var service = new PersistenceService(world);
        services.add(service);
        return service;
    }

    private static PlayerData snapshot(String hash, long changedAt) {
        var data = new PlayerData(USERNAME);
        data.password = hash;
        data.lastPasswordChangeAt = changedAt;
        data.databaseId = 1;
        data.rights = PlayerRights.PLAYER;
        data.skills = new Skill[0];
        return data;
    }

    /**
     * Uses the same atomic writer and codec as the file serializer, inside the test temporary directory.
     *
     * @author lare96
     */
    private static final class JsonFixture extends GameSerializer {
        private final Path file;
        private boolean commitAndThrow;
        private boolean failBeforeCommit;
        private int failedReads;

        private JsonFixture(Path file) {
            this.file = file;
        }

        @Override
        public PlayerData loadPlayer(World world, String username) {
            if (failedReads > 0) {
                failedReads--;
                throw new IllegalStateException("Fixture database unavailable for readback");
            }
            try {
                return Files.exists(file)
                        ? Attribute.getGsonInstance().fromJson(Files.readString(file), PlayerData.class)
                        : null;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void savePlayer(World world, String username, PlayerData data) {
            if (failBeforeCommit) {
                throw new IllegalStateException("Fixture transaction did not commit");
            }
            try {
                JsonGameSerializer.writeAtomically(file, Attribute.getGsonInstance().toJson(data));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (commitAndThrow) {
                commitAndThrow = false;
                throw new IllegalStateException("Fixture committed but could not acknowledge");
            }
        }

        @Override
        public boolean deletePlayer(World world, String username) {
            return false;
        }
    }
}
