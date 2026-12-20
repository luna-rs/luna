package io.luna.game.persistence;

import com.google.common.base.Stopwatch;
import com.google.common.util.concurrent.AbstractIdleService;
import com.google.common.util.concurrent.Striped;
import io.luna.LunaContext;
import io.luna.game.GameService;
import io.luna.game.LogoutService;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.util.ExecutorUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;

import static com.google.common.util.concurrent.Uninterruptibles.awaitTerminationUninterruptibly;
import static engine.trade.TradeInventoryKt.snapshotForPersistence;
import static org.apache.logging.log4j.util.Unbox.box;

/**
 * Asynchronous service for loading, saving, transforming, and deleting player data.
 * <p>
 * This service keeps persistence work off the main game thread by using a dedicated single-threaded worker. Expensive
 * file/database operations run on the worker, while reads or writes that touch live player state are synchronized back
 * onto the game thread through {@link GameService#sync(Runnable)}.
 * <p>
 * This is used by login, logout, administrative tooling, mass saves, and offline data edits.
 *
 * @author lare96
 */
public final class PersistenceService extends AbstractIdleService {

    /**
     * The logger for persistence events.
     */
    private static final Logger logger = LogManager.getLogger();
    private static final int CAPTURE_BATCH_SIZE = 16;
    private static final long CAPTURE_BATCH_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(5);
    private static final int SAVE_BATCH_SIZE = 32;
    private static final long SAVE_BATCH_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(25);

    /**
     * The active game world.
     */
    private final World world;

    /**
     * The shared Luna context.
     */
    private final LunaContext context;

    /**
     * The single-threaded executor used for persistence work.
     */
    private final ExecutorService worker;

    /**
     * Retains paired trade snapshots and final logout snapshots until they reach the account store.
     */
    private final PlayerSaveJournal journal;
    private final AtomicBoolean recoveryQueued = new AtomicBoolean();

    /**
     * Locks that make the age check and the write for one username a single step.
     */
    private final Striped<Lock> writeLocks = Striped.lock(64);

    /**
     * The sequence of the newest snapshot written for each username.
     */
    private final Map<String, Long> lastWritten = new ConcurrentHashMap<>();

    /**
     * Committed credentials that may be newer than a queued player snapshot.
     */
    private final Map<String, SavedPassword> savedPasswords = new ConcurrentHashMap<>();

    /**
     * Writes whose result could not be read back. Every later save resolves them under the account lock.
     */
    private final Map<String, SavedPassword> unresolvedPasswordWrites = new ConcurrentHashMap<>();

    /**
     * A hash and cooldown timestamp saved together by a password change.
     *
     * @author lare96
     */
    private record SavedPassword(String hash, long changedAt, long sequence) {
    }

    /**
     * Creates a new {@link PersistenceService}.
     *
     * @param world The world this service belongs to.
     */
    public PersistenceService(World world) {
        this(world, Path.of("data", "game", "save_recovery.json"));
    }

    PersistenceService(World world, Path journalFile) {
        this.world = world;
        this.context = world.getContext();
        journal = new PlayerSaveJournal(journalFile);
        worker = ExecutorUtils.threadPool("PersistenceServiceThread", 1);
    }

    @Override
    protected void startUp() throws Exception {
    }

    /**
     * Stops this service and waits for queued persistence work to finish.
     */
    @Override
    protected void shutDown() throws Exception {
        worker.shutdown();
        awaitTerminationUninterruptibly(worker);
        logger.warn("The persistence service has been shutdown.");
    }

    /**
     * Queues external persistent state changes on the same worker as player saves.
     * Shutdown waits for these operations along with ordinary persistence work.
     */
    public CompletableFuture<Void> execute(Runnable action) {
        return CompletableFuture.runAsync(action, worker);
    }

    /**
     * Replays saved snapshots while the world is offline, before loading account-dependent state.
     */
    public void recoverOnStartup() throws IOException {
        var serializer = world.getSerializerManager().getSerializer();
        journal.load(serializer);
        for (String username : journal.accounts()) {
            try {
                recoverPendingSave(username, serializer, true);
            } catch (RuntimeException error) {
                throw new IOException("Could not recover the saved snapshot for " + username + ".", error);
            }
        }
    }

    /**
     * Stages both post-trade snapshots together on the game thread. Account writes flush this batch before saving
     * anything that can depend on the transfer. A temporary participant has no account snapshot.
     */
    public void journalTrade(PlayerData first, PlayerData second) {
        if ((first == null && second == null) || world.getSerializerManager().isPassive()) {
            return;
        }
        journal.stage(first, second);
        retryJournalAsync();
    }

    /**
     * Stages a duel result as one write and signals when both outcomes are durable in the recovery journal.
     */
    public CompletableFuture<Void> journalDuel(PlayerData first, PlayerData second) {
        if ((first == null && second == null) || world.getSerializerManager().isPassive()) {
            return CompletableFuture.completedFuture(null);
        }
        var durable = new CompletableFuture<Void>();
        journal.stage(durable, first, second);
        retryJournalAsync();
        return durable;
    }

    /**
     * Queues a journal recovery attempt without blocking the game thread.
     */
    public void retryJournalAsync() {
        if (recoveryQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                recoveryQueued.set(false);
                retrySaveJournal();
            });
        }
    }

    /**
     * Retains the final snapshot before the player leaves the world. The logout worker writes it to the journal
     * before trying the account store.
     */
    public void journalLogout(PlayerData data) {
        if (!world.getSerializerManager().isPassive()) {
            journal.stage(data);
        }
    }

    /**
     * Attempts a retained account write. An unsuccessful snapshot stays available for the next recovery attempt.
     */
    public void recoverSave(String username) {
        Lock lock = writeLocks.get(username);
        lock.lock();
        try {
            recoverPendingSave(username, world.getSerializerManager().getSerializer(), false);
        } finally {
            lock.unlock();
        }
    }

    private void retrySaveJournal() {
        try {
            journal.flush(world.getSerializerManager().getSerializer());
        } catch (RuntimeException error) {
            logger.error("Could not write the player save journal. Pending snapshots are retained in memory.", error);
            return;
        }
        for (String username : journal.accounts()) {
            try {
                recoverSave(username);
            } catch (RuntimeException error) {
                logger.error("The journaled snapshot for {} is still pending.", username, error);
            }
        }
    }

    /**
     * Finishes an account's journaled write before another caller reads or replaces its save. The account lock is
     * held at runtime. Startup owns the world exclusively and also reconciles passwords committed before a crash.
     */
    private void recoverPendingSave(String username, GameSerializer serializer, boolean startup) {
        journal.flush(serializer);
        var entry = journal.get(username);
        if (entry == null) {
            return;
        }
        PlayerData data = entry.data();
        var json = entry.json().deepCopy();
        if (startup) {
            var existing = serializer.loadPlayer(world, username, data.isBot);
            if (serializer instanceof SqlGameSerializer && data.databaseId != -1 &&
                    (existing == null || existing.databaseId != data.databaseId)) {
                throw new IllegalStateException("The recovery snapshot no longer matches the saved account ID.");
            }
            if (existing != null && existing.lastPasswordChangeAt > data.lastPasswordChangeAt) {
                data.password = existing.password;
                data.lastPasswordChangeAt = existing.lastPasswordChangeAt;
            }
        } else {
            resolvePasswordWrite(username);
            retainSavedPassword(username, data);
        }
        json.addProperty("password", data.password);
        json.addProperty("last_password_change_at", data.lastPasswordChangeAt);
        serializer.savePlayer(world, username, data, json);
        lastWritten.merge(username, data.getSequence(), Math::max);
        journal.clear(serializer, username, entry);
    }

    /**
     * Loads durable player data under the same lock as account writes. Call on a worker thread.
     *
     * @param username The canonical name of the account.
     * @return The saved account data, or {@code null} if no record exists.
     */
    public PlayerData loadSavedPlayer(String username) {
        Lock lock = writeLocks.get(username);
        lock.lock();
        try {
            var serializer = world.getSerializerManager().getSerializer();
            recoverPendingSave(username, serializer, false);
            PlayerData data = serializer.loadPlayer(world, username);
            settlePasswordWrite(username, data);
            return data;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Loads a player's data, applies a mutation, and saves or reapplies the result.
     * <p>
     * If the player is online, a fresh save snapshot is created from the live player on the game thread, transformed,
     * and loaded back into that same player. If the player is offline, the saved data is loaded and saved on the
     * persistence worker.
     * <p>
     * Any pending logout save for the same username is allowed to complete before the transform begins.
     *
     * @param username The username whose data should be transformed.
     * @param action The mutation to apply to the player's saved data.
     * @return A future that completes when the transform has finished.
     */
    public CompletableFuture<Void> transform(String username, Consumer<PlayerData> action) {
        Consumer<Player> playerOnline = player -> {
            try {
                PlayerData saveData = player.createSaveData(); // Create current save data.
                if (saveData == null) {
                    return;
                }
                action.accept(saveData); // Transform it.
                saveData.load(player); // Load it into the player since they're online.
            } catch (Exception e) {
                throw new CompletionException(e);
            }
            logger.debug("Finished transforming {}'s data while online.", username);
        };
        Runnable playerOffline = () -> {
            Stopwatch timer = Stopwatch.createStarted();
            try {
                PlayerData data = loadSavedPlayer(username);
                if (data == null) {
                    logger.warn("No player data available for {}.", username);
                    return;
                }
                action.accept(data);
                // Loaded data has no sequence. It's the newest state, since pending logout saves finished first.
                data.restamp();
                write(username, data);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
            logger.debug("Finished transforming {}'s data while offline (took {}ms).", username,
                    box(timer.elapsed().toMillis()));
        };
        return CompletableFuture.runAsync(() -> {
            // Wait for any pending saves to finish.
            world.getLogoutService().waitForSave(username);
            Optional<Player> playerOptional = world.getPlayer(username);
            if (playerOptional.isPresent()) {
                // Player is online, do online transformation on game thread.
                Player player = playerOptional.get();
                context.getGame().sync(() -> playerOnline.accept(player)).join();
            } else {
                // Otherwise do offline transformation.
                playerOffline.run();
            }
        }, worker);
    }

    /**
     * Loads a player's data.
     * <p>
     * Online players are snapshotted from live state on the game thread. Offline players are loaded from persistent
     * storage on the persistence worker.
     *
     * @param username The username to load.
     * @return A future that completes with the player's data, or {@code null} if no saved data exists.
     */
    public CompletableFuture<PlayerData> load(String username) {
        Player player = world.getPlayerMap().get(username);
        if (player != null) {
            return context.getGame().sync(player::createSaveData);
        }
        return CompletableFuture.supplyAsync(() -> {
            var timer = Stopwatch.createStarted();
            var data = loadSavedPlayer(username);
            logger.debug("Finished loading {}'s data (took {}ms).", username, box(timer.elapsed().toMillis()));
            return data;
        }, worker);
    }

    /**
     * Saves a player's current live state.
     * <p>
     * The player's save data is first created on the game thread, then passed to {@link #save(String, PlayerData)} for
     * asynchronous persistence.
     *
     * @param player The player to save.
     * @return A future that completes when the save finishes.
     */
    public CompletableFuture<Void> save(Player player) {
        return context.getGame().sync(() -> snapshotForPersistence(player)).
                thenCompose(data -> save(player.getUsername(), data));
    }

    /**
     * Saves the supplied player data under the given username.
     * <p>
     * This request fails if the same player is currently being serviced by {@link LogoutService}, because logout already
     * owns that save operation. A {@code null} data payload is treated as a no-op.
     *
     * @param username The username to save under.
     * @param data The player data to save.
     * @return A future that completes when the save finishes.
     */
    public CompletableFuture<Void> save(String username, PlayerData data) {
        IllegalStateException ex = new IllegalStateException("This player is already being serviced by LogoutService.");
        if (data == null) {
            // No data to save.
            return CompletableFuture.completedFuture(null);
        } else if (world.getLogoutService().isSavePending(username)) {
            // The LogoutService will handle the saving.
            return CompletableFuture.failedFuture(ex);
        }
        return CompletableFuture.runAsync(() -> {
            if (world.getLogoutService().isSavePending(username)) {
                throw ex;
            }
            var timer = Stopwatch.createStarted();
            write(username, data);

            long ms = timer.elapsed().toMillis();
            logger.debug("Finished saving {}'s data (took {}ms).", username, box(ms));
        }, worker);
    }

    /**
     * Commits a password change on the account write lock without changing live credentials before the write.
     *
     * @param snapshot The player's normal snapshot taken on the game thread.
     * @param hash The prepared password hash.
     * @return The epoch milliseconds saved atomically with the hash.
     */
    public CompletableFuture<Long> savePasswordChange(PlayerData snapshot, String hash) {
        String username = snapshot.getUsername();
        Objects.requireNonNull(hash);
        return CompletableFuture.supplyAsync(() -> {
            Lock lock = writeLocks.get(username);
            lock.lock();
            try {
                var serializer = world.getSerializerManager().getSerializer();
                if (serializer instanceof PassiveGameSerializer) {
                    throw new IllegalStateException("Password changes require a persistent account.");
                }
                recoverPendingSave(username, serializer, false);
                resolvePasswordWrite(username);
                Long last = lastWritten.get(username);
                PlayerData data = last != null && snapshot.getSequence() < last
                        ? Objects.requireNonNull(serializer.loadPlayer(world, username))
                        : snapshot;
                retainSavedPassword(username, data);
                long changedAt = System.currentTimeMillis();
                if (PlayerCredentials.passwordChangeWaitMillis(data.lastPasswordChangeAt, changedAt) > 0) {
                    throw new IllegalStateException("The password change cooldown has not elapsed.");
                }
                data.password = hash;
                data.lastPasswordChangeAt = changedAt;
                var change = new SavedPassword(hash, changedAt, data.getSequence());
                try {
                    saveSnapshot(username, data);
                } catch (RuntimeException error) {
                    // An error while returning a connection can follow an already committed transaction.
                    unresolvedPasswordWrites.put(username, change);
                    PlayerData stored;
                    try {
                        stored = serializer.loadPlayer(world, username);
                    } catch (RuntimeException verificationError) {
                        error.addSuppressed(verificationError);
                        throw error;
                    }
                    if (!settlePasswordWrite(username, stored)) {
                        throw error;
                    }
                }
                savedPasswords.put(username, change);
                return changedAt;
            } finally {
                lock.unlock();
            }
        }, worker);
    }

    /**
     * Saves online non-temporary players. Runtime captures and writes are bounded, while shutdown saves every
     * non-temporary account synchronously.
     */
    public CompletableFuture<Void> saveAll(boolean shutdown) {
        if (shutdown) {
            saveAtShutdown();
            return CompletableFuture.completedFuture(null);
        }
        return saveOnline(false);
    }

    /**
     * Saves online human players during periodic autosave. Bots still save during logout and shutdown.
     */
    public CompletableFuture<Void> savePlayers() {
        return saveOnline(true);
    }

    private CompletableFuture<Void> saveOnline(boolean humansOnly) {
        var timer = Stopwatch.createStarted();
        return context.getGame().sync(() -> world.getPlayerMap().values().stream()
                        .filter(player -> eligibleForMassSave(player, humansOnly))
                        .map(Player::getUsername).toList().iterator())
                .thenCompose(accounts -> execute(this::retrySaveJournal).thenApply(ignored -> accounts))
                .thenCompose(accounts -> captureAndWrite(accounts, humansOnly))
                .thenRun(() -> logger.info("{} complete (took {}ms).",
                        humansOnly ? "Player autosave" : "Mass save", box(timer.elapsed().toMillis())));
    }

    private CompletableFuture<Void> captureAndWrite(Iterator<String> accounts, boolean humansOnly) {
        if (!accounts.hasNext()) return CompletableFuture.completedFuture(null);
        return context.getGame().sync(() -> {
            var snapshots = new ArrayList<PlayerData>(CAPTURE_BATCH_SIZE);
            long started = System.nanoTime();
            for (int count = 0; count < CAPTURE_BATCH_SIZE && accounts.hasNext(); count++) {
                Player player = world.getPlayerMap().get(accounts.next());
                if (eligibleForMassSave(player, humansOnly)) {
                    PlayerData data = snapshotMassSavePlayer(player, false);
                    if (data != null) snapshots.add(data);
                }
                if (System.nanoTime() - started >= CAPTURE_BATCH_BUDGET_NANOS) break;
            }
            return snapshots;
        }).thenCompose(snapshots -> writeBatches(snapshots.iterator()))
                .thenCompose(ignored -> captureAndWrite(accounts, humansOnly));
    }

    private CompletableFuture<Void> writeBatches(Iterator<PlayerData> snapshots) {
        if (!snapshots.hasNext()) return CompletableFuture.completedFuture(null);
        return execute(() -> {
            long started = System.nanoTime();
            for (int count = 0; count < SAVE_BATCH_SIZE && snapshots.hasNext(); count++) {
                writeMassSaveSnapshot(snapshots.next(), false);
                if (System.nanoTime() - started >= SAVE_BATCH_BUDGET_NANOS) break;
            }
        }).thenCompose(ignored -> writeBatches(snapshots));
    }

    private static boolean eligibleForMassSave(Player player, boolean humansOnly) {
        return player != null && (!player.isBot() || !humansOnly && !player.asBot().isTemporary());
    }

    private PlayerData snapshotMassSavePlayer(Player player, boolean shutdown) {
        String username = player.getUsername();
        if (!shutdown && world.getLogoutService().hasRequest(username)) return null;
        try {
            return snapshotForPersistence(player);
        } catch (Exception e) {
            logger.error("Issue creating {}'s save data during mass save.", username, e);
            return null;
        }
    }

    private void saveAtShutdown() {
        var timer = Stopwatch.createStarted();
        var humans = new ArrayList<PlayerData>();
        for (Player player : world.getPlayerMap().values()) {
            if (!eligibleForMassSave(player, true)) continue;
            PlayerData data = snapshotMassSavePlayer(player, true);
            if (data != null) humans.add(data);
        }
        humans.forEach(this::journalLogout);
        retrySaveJournal();
        humans.forEach(data -> writeMassSaveSnapshot(data, true));
        for (Player player : world.getPlayerMap().values()) {
            if (!player.isBot() || !eligibleForMassSave(player, false)) continue;
            PlayerData data = snapshotMassSavePlayer(player, true);
            if (data != null) writeMassSaveSnapshot(data, true);
        }
        logger.info("Mass save complete (took {}ms).", box(timer.elapsed().toMillis()));
    }

    private void writeMassSaveSnapshot(PlayerData data, boolean shutdown) {
        String username = data.getUsername();
        if (!shutdown && world.getLogoutService().isSavePending(username)) return;
        try {
            write(username, data);
        } catch (Exception e) {
            logger.error("Issue saving {}'s data during mass save.", username, e);
        }
    }

    /**
     * Saves all online non-temporary players asynchronously.
     *
     * @return A future that completes when the mass save finishes.
     */
    public CompletableFuture<Void> saveAll() {
        return saveAll(false);
    }

    /**
     * Writes a player's data, unless a newer snapshot of that player has already been written.
     * <p>
     * Every player save goes through here: logout saves on the {@link LogoutService} workers, and single saves, mass
     * saves and offline transforms on this service's worker. A snapshot that waited behind other writes can't replace
     * a newer save.
     *
     * @param username The username to save under.
     * @param data The player data to save.
     * @return {@code true} if the data was written, {@code false} if it was older than the last write.
     */
    public boolean write(String username, PlayerData data) {
        Lock lock = writeLocks.get(username);
        lock.lock();
        try {
            recoverPendingSave(username, world.getSerializerManager().getSerializer(), false);
            resolvePasswordWrite(username);
            Long last = lastWritten.get(username);
            if (last != null && data.getSequence() < last) {
                logger.debug("Skipped an older snapshot of {}.", username);
                return false;
            }
            saveSnapshot(username, data);
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void saveSnapshot(String username, PlayerData data) {
        retainSavedPassword(username, data);
        world.getSerializerManager().getSerializer().savePlayer(world, username, data);
        lastWritten.merge(username, data.getSequence(), Math::max);
    }

    /**
     * Preserves a password change in snapshots captured before the game thread installed it.
     */
    private void retainSavedPassword(String username, PlayerData data) {
        SavedPassword saved = savedPasswords.get(username);
        if (saved != null && data.lastPasswordChangeAt < saved.changedAt) {
            data.password = saved.hash;
            data.lastPasswordChangeAt = saved.changedAt;
        }
    }

    /**
     * Reads the authoritative state before a full save if a password commit had an unknown result.
     */
    private void resolvePasswordWrite(String username) {
        if (unresolvedPasswordWrites.containsKey(username)) {
            var serializer = world.getSerializerManager().getSerializer();
            settlePasswordWrite(username, serializer.loadPlayer(world, username));
        }
    }

    /**
     * Protects a verified commit from later snapshots and clears a failed attempt after a successful read.
     */
    private boolean settlePasswordWrite(String username, PlayerData stored) {
        SavedPassword change = unresolvedPasswordWrites.remove(username);
        if (change == null || stored == null || stored.lastPasswordChangeAt != change.changedAt ||
                !change.hash.equals(stored.password)) {
            return false;
        }
        savedPasswords.put(username, change);
        lastWritten.merge(username, change.sequence, Math::max);
        return true;
    }

    /**
     * Deletes all saved data for a username.
     * <p>
     * If the player is online, they are forcefully logged out first. Deletion only continues after the player has left
     * the world and any pending logout save has completed.
     *
     * @param username The username whose save data should be deleted.
     * @return A future that completes with {@code true} if a save record was deleted, or {@code false} if no record was
     * found.
     */
    public CompletableFuture<Boolean> delete(String username) {
        Player player = world.getPlayerMap().get(username);
        CompletableFuture<Void> logout = player != null ?
                context.getGame().sync(player::forceLogout) : null;
        return CompletableFuture.supplyAsync(() -> {
            if (logout != null) {
                logout.join();
            }
            if (world.getPlayerMap().containsKey(username)) {
                throw new IllegalStateException("The player should be fully logged out before deleting!");
            }
            world.getLogoutService().waitForSave(username);
            Stopwatch timer = Stopwatch.createStarted();
            boolean successful;
            Lock lock = writeLocks.get(username);
            lock.lock();
            try {
                var serializer = world.getSerializerManager().getSerializer();
                recoverPendingSave(username, serializer, false);
                successful = serializer.deletePlayer(world, username);
                if (successful) {
                    lastWritten.remove(username);
                    savedPasswords.remove(username);
                    unresolvedPasswordWrites.remove(username);
                }
            } finally {
                lock.unlock();
            }
            if (successful) {
                world.getBotManager().getClanRegistry().update(username, false);
                logger.info("Save record for {} has been deleted (took {}ms).", username, box(timer.elapsed().toMillis()));
            } else {
                logger.warn("Could not find record to delete for {}.", username);
            }
            return successful;
        }, worker);
    }
}
