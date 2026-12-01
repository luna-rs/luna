package io.luna.game.persistence;

import io.luna.game.model.World;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads and durably updates the hashed address list used by both login transports.
 *
 * @author lare96
 */
public final class IpBanList {

    private static final Path FILE = Path.of("data", "net", "blacklisted_addresses.txt");

    private final Path file;
    private final IpAddressHash hasher;
    private volatile Set<String> hashes = Set.of();
    private List<String> storedLines = List.of();
    private boolean hasLegacyBans;

    IpBanList(Path file, IpAddressHash hasher) {
        this.file = file;
        this.hasher = hasher;
    }

    /**
     * Loads the world key and reads the ban list without modifying it.
     */
    public static IpBanList load(World world, boolean production) throws IOException {
        var serializer = world.getSerializerManager().getSerializer();
        var lines = Files.notExists(FILE) ? List.<String>of() : Files.readAllLines(FILE);
        var hasher = IpAddressHash.load(production,
                () -> lines.stream().map(String::strip).anyMatch(IpAddressHash::isVersioned)
                        || serializer.hasIpHashes(world));
        var bans = new IpBanList(FILE, hasher);
        bans.load(lines);
        return bans;
    }

    void load(List<String> lines) throws IOException {
        var loaded = new LinkedHashSet<String>();
        boolean legacy = false;
        for (String line : lines) {
            String value = line.strip();
            if (IpAddressHash.isVersioned(value)) {
                hasher.verify(value);
                loaded.add(value);
                continue;
            }
            String hash = hasher.hash(value);
            if (hash != null) {
                loaded.add(hash);
                legacy = true;
            }
        }
        hashes = Collections.unmodifiableSet(loaded);
        storedLines = List.copyOf(lines);
        hasLegacyBans = legacy;
    }

    /**
     * Converts legacy addresses in the configured save store and ban file while the world is offline.
     */
    public void migrateLegacyAddresses(World world) throws IOException {
        world.getSerializerManager().getSerializer().migrateIpAddresses(world, hasher);
        migrateLegacyBans();
    }

    void migrateLegacyBans() throws IOException {
        if (hasLegacyBans) {
            var converted = storedLines.stream().map(line -> {
                String hash = hasher.hash(line.strip());
                return hash == null ? line : hash;
            }).toList();
            write(converted);
            storedLines = converted;
            hasLegacyBans = false;
        }
    }

    /**
     * Validates a saved hash against the current world key.
     */
    public void verifyIpHash(String hash) throws IOException {
        hasher.verify(hash);
    }

    /**
     * Returns the hash for a verified live address.
     */
    public String hashAddress(String address) {
        return hasher.hash(address);
    }

    /**
     * Checks whether the hashed address is banned.
     */
    public boolean contains(String hash) {
        return hashes.contains(hash);
    }

    /**
     * Persists a new ban before making it visible to admission checks.
     */
    public synchronized boolean add(String hash) throws IOException {
        hasher.verify(hash);
        if (hashes.contains(hash)) {
            return false;
        }
        var updatedLines = new ArrayList<>(storedLines);
        updatedLines.add(hash);
        write(updatedLines);
        var updatedHashes = new LinkedHashSet<>(hashes);
        updatedHashes.add(hash);
        storedLines = updatedLines;
        hashes = Collections.unmodifiableSet(updatedHashes);
        return true;
    }

    private void write(List<String> updated) throws IOException {
        JsonGameSerializer.writeAtomically(file, String.join("\n", updated) + "\n");
    }
}
