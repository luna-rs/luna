package io.luna.game.persistence;

import api.attr.Attr;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.luna.game.model.mob.PlayerCredentials;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * A write-ahead journal for trade and logout snapshots. Both sides of a trade enter the same atomic replacement.
 * A snapshot stays in the journal until its account store has accepted it.
 *
 * @author lare96
 */
final class PlayerSaveJournal {

    /**
     * A snapshot and the exact JSON to replay, including types and numeric values in nested save data.
     *
     * @author lare96
     */
    record Entry(PlayerData data, JsonObject json) {
    }

    private final Path file;

    /**
     * Only this lock is used on the game thread. It never spans serialization or disk I/O.
     */
    private final Object stagingLock = new Object();
    private Map<String, PlayerData> staged = new LinkedHashMap<>();
    private final List<CompletableFuture<Void>> stagedReceipts = new ArrayList<>();
    private final Map<String, PlayerData> unflushed = new LinkedHashMap<>();
    private final List<CompletableFuture<Void>> unflushedReceipts = new ArrayList<>();
    private Map<String, Entry> durable = new LinkedHashMap<>();

    PlayerSaveJournal(Path file) {
        this.file = file;
    }

    /**
     * Stages the snapshots as a group. A newer snapshot of an account already includes its earlier transfers.
     */
    void stage(PlayerData... snapshots) {
        stage(null, snapshots);
    }

    /**
     * Links a settlement receipt to the batch containing its account snapshots.
     */
    void stage(CompletableFuture<Void> receipt, PlayerData... snapshots) {
        synchronized (stagingLock) {
            for (PlayerData data : snapshots) {
                if (data != null) {
                    staged.put(data.getUsername(), data);
                }
            }
            if (receipt != null) {
                stagedReceipts.add(receipt);
            }
        }
    }

    /**
     * Reads the journal before the world opens. An unreadable record must stop recovery and startup.
     */
    synchronized void load(GameSerializer serializer) throws IOException {
        String contents;
        try {
            contents = Files.readString(file);
        } catch (NoSuchFileException absent) {
            return;
        }
        try {
            var root = JsonParser.parseString(contents).getAsJsonObject();
            var players = root.getAsJsonObject("players");
            if (players.isEmpty()) {
                return;
            }
            if (!root.get("serializer").getAsString().equals(serializer.getClass().getName())) {
                throw new IllegalStateException("The journal belongs to a different game serializer.");
            }
            var gson = Attr.gson();
            for (var entry : players.entrySet()) {
                String username = entry.getKey();
                if (!username.equals(PlayerCredentials.canonicalUsername(username).orElse(null))) {
                    throw new IllegalStateException("Invalid recovery account name.");
                }
                var snapshot = entry.getValue().getAsJsonObject();
                var json = snapshot.getAsJsonObject("snapshot");
                var data = gson.fromJson(json, PlayerData.class);
                data.isBot = snapshot.get("bot").getAsBoolean();
                durable.put(username, new Entry(data, json));
            }
        } catch (RuntimeException error) {
            throw new IOException("Could not read the player save journal at " + file, error);
        }
    }

    /**
     * Publishes all staged snapshots before any account can write game state that depends on them.
     */
    synchronized void flush(GameSerializer serializer) {
        Map<String, PlayerData> batch;
        synchronized (stagingLock) {
            batch = Map.of();
            if (!staged.isEmpty()) {
                batch = staged;
                staged = new LinkedHashMap<>();
                unflushedReceipts.addAll(stagedReceipts);
                stagedReceipts.clear();
            }
        }
        unflushed.putAll(batch);
        if (unflushed.isEmpty()) {
            return;
        }
        var gson = Attr.gson();
        Map<String, Entry> next = new LinkedHashMap<>(durable);
        unflushed.forEach((name, data) ->
                next.put(name, new Entry(data, JsonParser.parseString(gson.toJson(data)).getAsJsonObject())));
        store(serializer, next);
        unflushed.clear();
        unflushedReceipts.forEach(receipt -> receipt.complete(null));
        unflushedReceipts.clear();
    }

    synchronized Set<String> accounts() {
        return Set.copyOf(durable.keySet());
    }

    synchronized Entry get(String username) {
        return durable.get(username);
    }

    /**
     * Removes a completed snapshot without dropping a newer one published during the account write.
     */
    synchronized void clear(GameSerializer serializer, String username, Entry entry) {
        if (durable.get(username) == entry) {
            Map<String, Entry> next = new LinkedHashMap<>(durable);
            next.remove(username);
            store(serializer, next);
        }
    }

    private void store(GameSerializer serializer, Map<String, Entry> next) {
        var players = new JsonObject();
        next.forEach((name, entry) -> {
            var player = new JsonObject();
            player.addProperty("bot", Boolean.TRUE.equals(entry.data().isBot));
            player.add("snapshot", entry.json());
            players.add(name, player);
        });
        var root = new JsonObject();
        root.addProperty("serializer", serializer.getClass().getName());
        root.add("players", players);
        try {
            JsonGameSerializer.writeAtomically(file, root.toString());
        } catch (IOException error) {
            throw new UncheckedIOException("Could not persist the player save journal at " + file, error);
        }
        durable = next;
    }
}
