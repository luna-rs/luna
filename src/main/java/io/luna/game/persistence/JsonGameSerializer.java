package io.luna.game.persistence;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.luna.game.model.World;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.game.model.mob.attr.Attribute;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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

    private static final String IP_HASH = "last_ip_hash";
    private static final String CAMEL_IP_HASH = "lastIpHash";
    private static final String LEGACY_IP = "last_ip";
    private static final String CAMEL_LEGACY_IP = "lastIp";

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
                if (data.has(IP_HASH) || data.has(CAMEL_IP_HASH)) {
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
                    verifyIpHash(hasher, data.get(IP_HASH));
                    verifyIpHash(hasher, data.get(CAMEL_IP_HASH));
                    if (data.has(LEGACY_IP) || data.has(CAMEL_LEGACY_IP) || data.has(CAMEL_IP_HASH)) {
                        legacySaves.add(save);
                    }
                }
            }
        }
        for (Path save : legacySaves) {
            JsonObject data = readSave(save);
            String hash = addressString(data.get(IP_HASH));
            String alternateHash = addressString(data.remove(CAMEL_IP_HASH));
            String raw = addressString(data.remove(LEGACY_IP));
            String alternateRaw = addressString(data.remove(CAMEL_LEGACY_IP));
            if (hash == null) {
                hash = alternateHash != null ? alternateHash : hasher.hash(raw != null ? raw : alternateRaw);
            }
            if (hash != null) {
                data.addProperty(IP_HASH, hash);
            }
            writeAtomically(save, data.toString());
        }
    }

    private static void verifyIpHash(IpAddressHash hasher, JsonElement value) throws IOException {
        if (value != null && !value.isJsonNull()) {
            String hash = addressString(value);
            hasher.verify(hash == null ? "" : hash);
        }
    }

    private static String addressString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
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
        Path parentDir = getParentDir(world, username);
        Path dir = parentDir.resolve(username + ".json");
        if (!Files.exists(dir)) {
            return null;
        }
        try {
            PlayerData data = Attribute.getGsonInstance().fromJson(Files.readString(dir), PlayerData.class);
            if (data == null) {
                // An empty file is a broken save, not a new account.
                throw new IllegalStateException(dir + " has no player data.");
            }
            return data;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void savePlayer(World world, String username, PlayerData data) {
        Path file = getDir(world, username);
        try {
            writeAtomically(file, Attribute.getGsonInstance().toJson(data));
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
    private static void forceDirectory(Path directory) {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | UnsupportedOperationException ignored) {
            // Some providers, including Windows, cannot open directories as FileChannels.
        }
    }

    @Override
    public boolean deletePlayer(World world, String username) {
        try {
            return Files.deleteIfExists(getDir(world, username));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Returns a direct path to this player's persistent data file.
     *
     * @param username The username of the player.
     * @return The direct path.
     */
    private Path getDir(World world, String username) {
        Path parentDir = getParentDir(world, username);
        return parentDir.resolve(username + ".json");
    }

    /**
     * Returns a direct path to the folder of persistent data.
     *
     * @param username The username of the player.
     * @return The direct path.
     * @throws IllegalArgumentException If {@code username} is not a valid login username.
     */
    private Path getParentDir(World world, String username) {
        // The username becomes part of the path, so only names a login could use are accepted.
        if (!PlayerCredentials.isValidUsername(username)) {
            throw new IllegalArgumentException("Invalid username [" + username + "].");
        }
        return world.getBots().exists(username) ? BOT_DIR : PLAYER_DIR;
    }
}
