package io.luna.game.persistence;

import com.google.gson.JsonObject;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;

import java.io.IOException;

/**
 * An abstraction model that allows for interfacing between in-memory {@link Player} based models and external
 * data sources such as text files, JSON files, and SQL databases. Functions are usually applied within
 * {@link PersistenceService}.
 *
 * @author lare96
 */
public abstract class GameSerializer {

    /**
     * Checks whether any persisted active or pending bank PIN depends on a server-held key.
     */
    protected boolean hasProtectedBankPins(World world) throws IOException {
        throw new IOException("This game serializer cannot check saved bank PINs. "
                + "Set LUNA_BANK_PIN_KEY_FILE to a protected key file.");
    }

    /**
     * Checks whether any saved player address depends on a server-held key.
     */
    protected boolean hasIpHashes(World world) throws IOException {
        throw new IOException("This game serializer cannot check saved IP hashes. "
                + "Set LUNA_IP_HASH_KEY_FILE to a protected key file.");
    }

    /**
     * Converts saved addresses and validates hashes in the active save store while the server is offline.
     */
    void migrateIpAddresses(World world, IpAddressHash hasher) throws IOException {
    }

    /**
     * Loads {@link PlayerData} from an external data source.
     *
     * @param world The world context.
     * @param username The username of the player to load.
     * @return The loaded data, {@code null} if no data was found for the player.
     */
    public abstract PlayerData loadPlayer(World world, String username);

    /**
     * Loads the account before the saved bot roster has been populated.
     */
    PlayerData loadPlayer(World world, String username, boolean bot) {
        return loadPlayer(world, username);
    }

    /**
     * Saves {@link PlayerData} to an external data source.
     *
     * @param world The world context.
     * @param username The username of the player to save
     * @param data The data to save.
     */
    public abstract void savePlayer(World world, String username, PlayerData data);

    /**
     * Writes a journaled snapshot and preserves its serialized payload where supported.
     */
    void savePlayer(World world, String username, PlayerData data, JsonObject json) {
        savePlayer(world, username, data);
    }

    /**
     * Deletes a record matching {@code username} from an external data source.
     *
     * @param world The world context.
     * @param username The username of the record to delete.
     * @return {@code true} if the record was successfully deleted.
     */
    public abstract boolean deletePlayer(World world, String username);

}
