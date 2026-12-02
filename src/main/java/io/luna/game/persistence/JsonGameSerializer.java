package io.luna.game.persistence;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.luna.game.model.World;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.attr.Attribute;
import io.netty.util.internal.PlatformDependent;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@link GameSerializer} implementation that stores persistent player data in local {@code JSON} files.
 *
 * @author lare96
 */
public final class JsonGameSerializer extends GameSerializer {

    /**
     * The parent path to the local files.
     */
    private static final Path DIR;

    /**
     * The path to saved player files.
     */
    public static final Path PLAYER_DIR;

    /**
     * The path to saved bot files.
     */
    public static final Path BOT_DIR;

    static {
        try {
            DIR = Path.of("data", "game");
            PLAYER_DIR = DIR.resolve("saved_players");
            BOT_DIR = DIR.resolve("bots").resolve("saved_bots");
            Files.createDirectories(PLAYER_DIR);
            Files.createDirectories(BOT_DIR);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Override
    protected boolean hasProtectedBankPins(World world) throws IOException {
        return hasProtectedBankPins(PLAYER_DIR) || hasProtectedBankPins(BOT_DIR);
    }

    static boolean hasProtectedBankPins(Path directory) throws IOException {
        try (var saves = Files.newDirectoryStream(directory, "*.json")) {
            for (Path save : saves) {
                try (var reader = Files.newBufferedReader(save)) {
                    var attributes = JsonParser.parseReader(reader).getAsJsonObject().get("attributes");
                    if (attributes != null && !attributes.isJsonNull()) {
                        var values = attributes.getAsJsonObject();
                        if (isProtectedPin(values.get(BankPinCredential.ACTIVE))
                                || isProtectedPin(values.get(BankPinCredential.PENDING))) {
                            return true;
                        }
                    }
                } catch (IOException | JsonParseException | IllegalStateException e) {
                    throw new IOException("Could not check saved bank PINs in " + save, e);
                }
            }
        }
        return false;
    }

    private static boolean isProtectedPin(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                && value.getAsString().startsWith(BankPinCredential.VERSION);
    }

    @Override
    protected boolean hasIpHashes(World world) throws IOException {
        return hasIpHashes(PLAYER_DIR) || hasIpHashes(BOT_DIR);
    }

    static boolean hasIpHashes(Path directory) throws IOException {
        try (var saves = Files.newDirectoryStream(directory, "*.json")) {
            for (Path save : saves) {
                JsonObject data = readSave(save);
                if (IpAddressHash.hasSavedHash(data)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    void migrateIpAddresses(World world, IpAddressHash hasher) throws IOException {
        migrateIpAddresses(hasher, PLAYER_DIR, BOT_DIR);
    }

    static void migrateIpAddresses(IpAddressHash hasher, Path... directories) throws IOException {
        List<Path> legacySaves = new ArrayList<>();
        // Check the key against all existing hashes before rewriting any legacy saves.
        for (Path directory : directories) {
            try (var saves = Files.newDirectoryStream(directory, "*.json")) {
                for (Path save : saves) {
                    JsonObject data = readSave(save);
                    hasher.verifySavedHashes(data);
                    if (IpAddressHash.hasLegacyFields(data)) {
                        legacySaves.add(save);
                    }
                }
            }
        }
        for (Path save : legacySaves) {
            JsonObject data = readSave(save);
            hasher.migrateSavedFields(data);
            writeAtomically(save, data.toString());
        }
    }

    private static JsonObject readSave(Path save) throws IOException {
        try (var reader = Files.newBufferedReader(save)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException | JsonParseException | IllegalStateException e) {
            throw new IOException("Could not check saved IP hashes in " + save, e);
        }
    }

    @Override
    public PlayerData loadPlayer(World world, String username) {
        return readPlayer(getDir(world, username, null));
    }

    @Override
    PlayerData loadPlayer(World world, String username, boolean bot) {
        return readPlayer(getDir(world, username, bot));
    }

    private PlayerData readPlayer(Path file) {
        try {
            PlayerData data = Attribute.getGsonInstance().fromJson(Files.readString(file), PlayerData.class);
            if (data == null) {
                // An empty file is a broken save, not a new account.
                throw new IllegalStateException(file + " has no player data.");
            }
            return data;
        } catch (NoSuchFileException absent) {
            return null;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void savePlayer(World world, String username, PlayerData data) {
        writePlayer(getDir(world, username, null), Attribute.getGsonInstance().toJson(data));
    }

    @Override
    void savePlayer(World world, String username, PlayerData data, JsonObject json) {
        writePlayer(getDir(world, username, data.isBot), json.toString());
    }

    private void writePlayer(Path file, String json) {
        try {
            writeAtomically(file, json);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Replaces a JSON snapshot only after its new contents have been written and flushed.
     */
    static void writeAtomically(Path file, String json) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), file.getFileName() + ".", ".tmp");
        try {
            try (FileChannel output = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8));
                while (bytes.hasRemaining()) output.write(bytes);
                output.force(true);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(file.getParent());
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    /**
     * Flushes directory metadata on filesystems that expose directory channels.
     */
    private static void forceDirectory(Path directory) throws IOException {
        if (PlatformDependent.isWindows()) {
            // Windows does not expose directory channels through FileChannel.
            return;
        }
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (UnsupportedOperationException ignored) {
            // Some providers cannot open directories as FileChannels.
        }
    }

    @Override
    public boolean deletePlayer(World world, String username) {
        try {
            return Files.deleteIfExists(getDir(world, username, null));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Returns a direct path to this player's persistent data file.
     *
     * @param username The username of the player.
     * @param bot The saved bot identity during recovery, or {@code null} to consult the roster.
     * @return The direct path.
     * @throws IllegalArgumentException If {@code username} is not a valid login username.
     */
    private Path getDir(World world, String username, Boolean bot) {
        // The username becomes part of the path, so only names a login could use are accepted.
        if (!PlayerCredentials.isValidUsername(username)) {
            throw new IllegalArgumentException("Invalid username [" + username + "].");
        }
        boolean savedBot = bot != null ? bot : world.getBots().exists(username);
        return (savedBot ? BOT_DIR : PLAYER_DIR).resolve(username + ".json");
    }
}
