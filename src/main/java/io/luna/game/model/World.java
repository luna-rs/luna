package io.luna.game.model;

import io.luna.LunaContext;
import io.luna.game.GameService;
import io.luna.game.LoginService;
import io.luna.game.LogoutService;
import io.luna.game.event.impl.PlayerTickEvent;
import io.luna.game.model.chunk.ChunkManager;
import io.luna.game.model.collision.CollisionManager;
import io.luna.game.model.item.GroundItemList;
import io.luna.game.model.item.economy.WorldEconomy;
import io.luna.game.model.item.shop.ShopManager;
import io.luna.game.model.map.DynamicMapSpacePool;
import io.luna.game.model.mob.MobList;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.BotManager;
import io.luna.game.model.mob.bot.BotRepository;
import io.luna.game.model.object.GameObjectList;
import io.luna.game.persistence.GameSerializerManager;
import io.luna.game.persistence.PersistenceService;
import io.luna.game.task.Task;
import io.luna.game.task.TaskManager;
import io.luna.net.msg.out.NpcUpdateMessageWriter;
import io.luna.net.msg.out.PlayerUpdateMessageWriter;
import io.luna.util.ExecutorUtils;
import io.luna.util.SqlConnectionPool;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Phaser;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The primary world state container and tick processor.
 * <p>
 * {@link World} owns and coordinates:
 * <ul>
 *     <li>active players / NPCs ({@link MobList})</li>
 *     <li>login + logout staging ({@link LoginService}, {@link LogoutService})</li>
 *     <li>tick tasks ({@link TaskManager})</li>
 *     <li>chunk/entity spatial indexing ({@link ChunkManager})</li>
 *     <li>game objects and ground items ({@link GameObjectList}, {@link GroundItemList})</li>
 *     <li>collision ({@link CollisionManager})</li>
 *     <li>persistence ({@link PersistenceService})</li>
 *     <li>bots ({@link BotRepository}, {@link BotManager})</li>
 * </ul>
 * <h2>Threading model</h2>
 * <ul>
 *     <li>The main game loop ({@link #process()}) runs on the game thread (owned by {@link GameService}).</li>
 *     <li>Player/NPC logic, movement, actions, adding/removing mobs should occur on the game thread.</li>
 *     <li>Synchronization packet encoding is parallelized using {@link #updatePool}.</li>
 *     <li>{@link #playerMap} is a thread-safe index intended for lookups from any thread.</li>
 * </ul>
 *
 * @author lare96
 */
public final class World {

    /**
     * The asynchronous logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * Base name used for the update worker threads.
     */
    private static final String UPDATING_THREADS_NAME = "PlayerUpdatingThread";

    /**
     * Checks whether the current thread appears to be one of the update worker threads.
     *
     * @return {@code true} if the current thread name matches {@link #UPDATING_THREADS_NAME}.
     */
    public static boolean isUpdatingThread() {
        return Objects.equals(Thread.currentThread().getName(), UPDATING_THREADS_NAME);
    }

    /**
     * A runnable that encodes and queues per-player update packets.
     * <p>
     * This is executed on {@link #updatePool}. It is responsible for:
     * <ul>
     *     <li>encoding player updates ({@link PlayerUpdateMessageWriter})</li>
     *     <li>encoding NPC updates ({@link NpcUpdateMessageWriter})</li>
     *     <li>ensuring the {@link #synchronizer} barrier is released via {@code arriveAndDeregister()}</li>
     * </ul>
     */
    private final class PlayerSynchronizationTask implements Runnable {

        /**
         * The player being synchronized.
         */
        private final Player player;

        /**
         * Local players currently in-view for {@link #player}.
         */
        private final Collection<Player> localPlayers;

        /**
         * Local NPCs currently in-view for {@link #player}.
         */
        private final Collection<Npc> localNpcs;

        /**
         * Creates a new {@link PlayerSynchronizationTask}.
         *
         * @param player The player.
         * @param localPlayers The players local to {@code player}.
         * @param localNpcs The NPCs local to {@code player}.
         */
        private PlayerSynchronizationTask(Player player, Collection<Player> localPlayers, Collection<Npc> localNpcs) {
            this.player = player;
            this.localPlayers = localPlayers;
            this.localNpcs = localNpcs;
        }

        @Override
        public void run() {
            synchronized (player) {
                try {
                    player.queue(new PlayerUpdateMessageWriter(localPlayers));
                    player.queue(new NpcUpdateMessageWriter(localNpcs));
                } catch (Exception e) {
                    logger.warn("{} could not complete synchronization.", player, e);
                    player.forceLogout();
                } finally {
                    // Always release the barrier party for this player.
                    synchronizer.arriveAndDeregister();
                }
            }
        }
    }

    /**
     * The runtime context (configuration, cache, plugin system, etc).
     */
    private final LunaContext context;

    private final WorldYell yellChat = new WorldYell(this);

    /**
     * Active players currently in the world.
     * <p>
     * Capacity controls the maximum simultaneous players this world can hold. This list should be mutated
     * on the game thread.
     */
    private final MobList<Player> playerList = new MobList<>(this, 2000);

    /**
     * Active NPCs currently in the world.
     * <p>
     * This list should be mutated on the game thread.
     */
    private final MobList<Npc> npcList = new MobList<>(this, 16_384);

    /**
     * Repository of active bots (players flagged as bots).
     */
    private final BotRepository botRepository;

    /**
     * Bot definition/behavior manager.
     */
    private final BotManager botManager;

    /**
     * Login flow orchestrator.
     */
    private final LoginService loginService = new LoginService(this);

    /**
     * Logout flow orchestrator.
     */
    private final LogoutService logoutService = new LogoutService(this);

    /**
     * Persistence subsystem for saving/loading player data.
     */
    private final PersistenceService persistenceService;

    /**
     * Serializer registry used by persistence.
     */
    private final GameSerializerManager serializerManager = new GameSerializerManager();

    /**
     * Spatial chunk manager (lookup + view updates).
     */
    private final ChunkManager chunks = new ChunkManager(this);

    /**
     * Scheduled task manager (tick-based tasks).
     */
    private final TaskManager tasks = new TaskManager();

    /**
     * Shop manager.
     */
    private final ShopManager shops = new ShopManager();

    /**
     * Global game object list / manager.
     */
    private final GameObjectList objects = new GameObjectList(this);

    /**
     * Global ground item list / manager.
     */
    private final GroundItemList items = new GroundItemList(this);

    /**
     * Entity lookup manager.
     */
    private final WorldLocator locator = new WorldLocator(this);

    /**
     * Synchronization barrier used by {@link #synchronize()} to block until all per-player update tasks complete.
     * <p>
     * Initialized with 1 party for the game thread.
     */
    private final Phaser synchronizer = new Phaser(1);

    /**
     * Thread pool used to parallelize player synchronization packet encoding.
     */
    private final ExecutorService updatePool;

    /**
     * Monotonic tick counter (increments once per {@link #process()} call).
     */
    private final AtomicLong currentTick = new AtomicLong();

    /**
     * Thread-safe index of online players by username.
     * <p>
     * This is safe to access from any thread. It is intentionally separate from {@link #playerList}.
     */
    private final ConcurrentMap<String, Player> playerMap;

    /**
     * Collision system backing maps and snapshots.
     */
    private final CollisionManager collisionManager;

    /**
     * Database connection pool.
     */
    private final SqlConnectionPool connectionPool;

    /**
     * The world economy manager.
     */
    private final WorldEconomy economy;

    /**
     * The dynamic space pool managing map instance space.
     */
    private final DynamicMapSpacePool dynamicMapSpacePool;

    /**
     * Creates a new {@link World}.
     *
     * @param context The runtime context instance.
     */
    public World(LunaContext context) {
        this.context = context;

        playerMap = new ConcurrentHashMap<>();
        collisionManager = new CollisionManager(this);
        botRepository = new BotRepository(this);
        persistenceService = new PersistenceService(this);
        botManager = new BotManager(this);
        economy = new WorldEconomy(this);
        dynamicMapSpacePool = new DynamicMapSpacePool(context);

        // Initialize the connection pool.
        if (serializerManager.isSql()) {
            try {
                connectionPool = new SqlConnectionPool.Builder()
                        .poolName("LunaSqlPool")
                        .database("luna")
                        .build();
            } catch (Exception e) {
                logger.fatal("Fatal error creating SQL pool!", e);
                throw new RuntimeException(e);
            }
        } else {
            connectionPool = null;
        }

        // Initialize synchronization thread pool.
        updatePool = ExecutorUtils.threadPool(UPDATING_THREADS_NAME);
    }

    /**
     * Starts world subsystems that need to run once after construction.
     * <p>
     * This method is executed on the game thread.
     */
    public void start() {
        economy.startAsync();
        items.startExpirationTask();
        collisionManager.build(false);
        dynamicMapSpacePool.buildEmptySpacePool();
        botManager.load();
    }

    /**
     * Adds a player to the global online index.
     * <p>
     * This does not add them to {@link #playerList}; that is handled by login flow.
     *
     * @param player The player to index.
     */
    public void addPlayer(Player player) {
        playerMap.put(player.getUsername(), player);
    }

    /**
     * Removes a player from the global online index.
     * <p>
     * This does not remove them from {@link #playerList}; that is handled by logout flow.
     *
     * @param player The player to unindex.
     */
    public void removePlayer(Player player) {
        playerMap.remove(player.getUsername());
        if (player.isBot() && !player.isEventBot()) {
            botRepository.remove(player.asBot());
        }
    }

    /**
     * Schedules {@code task} to run on a future tick.
     *
     * @param task The task to schedule.
     */
    public void schedule(Task task) {
        tasks.schedule(task);
    }

    /**
     * Runs one iteration of the main game loop.
     * <p>
     * This method should <strong>never</strong> be called by anything other than the {@link GameService}.
     * The ordering of phases is important for correctness:
     * <ol>
     *     <li>finish login + logout staging</li>
     *     <li>run scheduled tasks</li>
     *     <li>pre-synchronization: cooldowns, client input, incoming impacts, phased actions, and movement retries</li>
     *     <li>synchronization: build block data + send update packets (parallel)</li>
     *     <li>post-synchronization: reset flags + flush</li>
     *     <li>housekeeping: chunk updates reset, bot event cleanup, collision snapshots</li>
     *     <li>tick increment</li>
     * </ol>
     */
    public void process() {

        // Add pending players that have just logged in.
        loginService.finishRequests();

        // Remove pending players that have just logged out.
        logoutService.finishRequests();

        // Process all tasks.
        tasks.runTaskIteration();

        // Handle world synchronization.
        preSynchronize();
        synchronize();
        postSynchronize();

        // Housekeeping that depends on synchronization having completed.
        chunks.resetUpdatedChunks();
        botManager.getInjectorManager().advanceTick();
        collisionManager.handleSnapshots();

        // Increment tick counter.
        currentTick.incrementAndGet();
    }

    /**
     * Advances combat readiness, consumes client input, and processes each mob's turn before synchronization.
     * <p>
     * Combat countdowns advance once before input can apply food delays. All eligible player input is then handled
     * before NPC turns begin. NPCs process aggression, incoming impacts, phased actions, walking, and reach retries;
     * players follow with controllers, tolerance, incoming impacts, phased actions, walking, reach retries, and bot
     * decisions.
     * <p>
     * Incoming effects precede outgoing combat within each recipient's turn. The method retains NPC-before-player
     * processing; it does not perform a global pass that delivers every hit before any mob may attack.
     */
    private void preSynchronize() {

        // Advance readiness once, before input can add food delays or incoming hits can set retaliation delays.
        for (Npc npc : npcList) {
            if (npc.getState() == EntityState.ACTIVE) {
                npc.getCombat().processAttackDelay();
            }
        }
        for (Player player : playerList) {
            player.getCombat().processAttackDelay();
        }

        // First handle all client input from players.
        for (Player player : playerList) {
            if (player.getClient().isPendingLogout()) {
                // No input to handle; the client should already appear logged out here.
                continue;
            }
            player.getClient().handleDecodedMessages();
            if (player instanceof Bot controller && controller.isConnectedPlayer()) {
                controller.processAutomationInput();
            }
        }

        // Then, pre-process NPC walking and action queues.
        for (Npc npc : npcList) {
            if (npc.getState() != EntityState.ACTIVE) {
                // Dead and waiting to respawn, nothing to process.
                continue;
            }
            try {
                npc.getAggression().process();
                npc.getCombat().getImpacts().process();
                npc.getActions().process();
                npc.getWalking().process();
                npc.getActions().processAfterMovement();
            } catch (Exception e) {
                npcList.remove(npc);
                logger.warn("{} could not complete pre-synchronization.", npc, e);
            }
        }

        /*
         * Finally, pre-process player walking and action queues.
         * Bot 'input' and brain processing is also handled here.
         */
        for (Player player : playerList) {
            try {
                player.getControllers().process();
                player.getTolerance().process();
                player.getCombat().getImpacts().process();
                player.getActions().process();
                player.getWalking().process();
                player.getActions().processAfterMovement();

                if (player instanceof Bot) {
                    player.asBot().process();
                }
                if (player.getState() == EntityState.ACTIVE) {
                    context.getPlugins().post(new PlayerTickEvent(player));
                }
            } catch (Exception e) {
                player.logout(true);
                logger.warn("{} could not complete pre-synchronization.", player, e);
            }
        }
    }

    /**
     * Synchronization phase: build update blocks and send synchronization packets.
     * <p>
     * This phase parallelizes per-player packet encoding using {@link #updatePool}. It uses {@link #synchronizer}
     * to ensure the game thread waits until all player tasks have completed.
     */
    private void synchronize() {

        // Build update block data (done on the game thread).
        for (Player player : playerList) {
            player.buildBlockData();
        }
        for (Npc npc : npcList) {
            npc.buildBlockData();
        }

        // Prepare synchronizer for parallel updating.
        synchronizer.bulkRegister(playerList.size());
        var visibility = new WorldLocator.VisibilityCache(chunks);
        for (Player player : playerList) {
            try {
                if (player.getClient().isPendingLogout()) {
                    // No point sending updates to a client that is leaving, or to bots (no real client view).
                    synchronizer.arriveAndDeregister();
                    continue;
                }

                /*
                 * Handle region changes before player updating to ensure no other packets related to it are sent.
                 * Queued data will be sent after updating completes, within the synchronization task.
                 */
                player.updateRegion();

                if(player.isBot()) {
                    // Bots don't need player updating.
                    synchronizer.arriveAndDeregister();
                    continue;
                }

                // Prepare local mobs for updating and encode them using our thread pool.
                var candidates = visibility.candidatesFor(player.getPosition());
                List<Player> localPlayers = candidates.visiblePlayersFor(player);
                List<Npc> localNpcs = candidates.visibleNpcsFor(player);
                updatePool.execute(new PlayerSynchronizationTask(player, localPlayers, localNpcs));
            } catch (Exception e) {
                logger.error("Error occurred while preparing player update request.", e);
                synchronizer.arriveAndDeregister();
            }
        }

        // Wait for all registered parties to finish.
        synchronizer.arriveAndAwaitAdvance();

        // Chunk updates go after player updating, so the client applies them to the height level it is now on.
        for (Player player : playerList) {
            if (player.getClient().isPendingLogout() || player.isBot()) {
                continue;
            }
            try {
                player.updateLocalView();
            } catch (Exception e) {
                logger.error("Error occurred while sending chunk updates.", e);
            }
        }
    }

    /**
     * Post-synchronization phase: reset per-tick update state and flush outbound buffers.
     * <p>
     * Responsibilities:
     * <ul>
     *     <li>reset update flags</li>
     *     <li>clear cached update block data</li>
     *     <li>flush player client buffers</li>
     * </ul>
     */
    private void postSynchronize() {

        // Reset data related to NPC updating.
        for (Npc npc : npcList) {
            try {
                npc.resetFlags();
                npc.clearCachedBlock();
                npc.getActions().normalize();
            } catch (Exception e) {
                npcList.remove(npc);
                logger.warn("{} could not complete post-synchronization.", npc, e);
            }
        }

        // Reset data related to player updating.
        for (Player player : playerList) {
            try {
                player.resetFlags();
                player.clearCachedBlock();
                player.getClient().flush();
                player.getActions().normalize();
            } catch (Exception e) {
                player.logout(true);
                logger.warn("{} could not complete post-synchronization.", player, e);
            }
        }
    }

    /**
     * Retrieves a player by username hash.
     * <p>
     * This scans {@link #playerList} and is intended for in-world logic where you already have hashes.
     *
     * @param username The username hash.
     * @return The player, if online.
     */
    public Optional<Player> getPlayer(long username) {
        return playerList.findFirst(player -> player.getUsernameHash() == username);
    }

    /**
     * Retrieves an online player by username.
     * <p>
     * This uses {@link #playerMap} and is safe to call from any thread.
     *
     * @param username The username.
     * @return The player, if online.
     */
    public Optional<Player> getPlayer(String username) {
        return Optional.ofNullable(playerMap.get(username));
    }

    /**
     * Asynchronously saves all players via {@link PersistenceService}.
     *
     * @return A future that completes when all save tasks complete.
     */
    public CompletableFuture<Void> saveAll() {
        return persistenceService.saveAll();
    }

    /**
     * Checks whether this world is at (or above) capacity.
     * <p>
     * This uses {@link #playerMap} size, which may include players in transitional states depending on your
     * login/logout flow. If you ever notice off-by-one behavior, consider basing this on {@link #playerList}
     * occupancy instead.
     *
     * @return {@code true} if the world is considered full.
     */
    public boolean isFull() {
        return playerMap.size() >= playerList.capacity() - 1;
    }

    /**
     * @return The runtime context.
     */
    public LunaContext getContext() {
        return context;
    }

    public WorldYell getYellChat() {
        return yellChat;
    }

    /**
     * @return The login service.
     */
    public LoginService getLoginService() {
        return loginService;
    }

    /**
     * @return The logout service.
     */
    public LogoutService getLogoutService() {
        return logoutService;
    }

    /**
     * @return The persistence service.
     */
    public PersistenceService getPersistenceService() {
        return persistenceService;
    }

    /**
     * @return The chunk manager.
     */
    public ChunkManager getChunks() {
        return chunks;
    }

    /**
     * @return The task manager.
     */
    public TaskManager getTasks() {
        return tasks;
    }

    /**
     * @return The active player list (game-thread owned).
     */
    public MobList<Player> getPlayers() {
        return playerList;
    }

    /**
     * @return The active NPC list (game-thread owned).
     */
    public MobList<Npc> getNpcs() {
        return npcList;
    }

    /**
     * @return The bot repository.
     */
    public BotRepository getBots() {
        return botRepository;
    }

    /**
     * @return The game object manager.
     */
    public GameObjectList getObjects() {
        return objects;
    }

    /**
     * @return The ground item manager.
     */
    public GroundItemList getItems() {
        return items;
    }

    /**
     * @return The entity lookup manager.
     */
    public WorldLocator getLocator() {
        return locator;
    }

    /**
     * @return The shop manager.
     */
    public ShopManager getShops() {
        return shops;
    }

    /**
     * @return The current world tick (monotonic).
     */
    public long getCurrentTick() {
        return currentTick.get();
    }

    /**
     * Returns the thread-safe online player index.
     * <p>
     * Safe to access from any thread. Treat {@link #playerList} separately (game-thread owned).
     *
     * @return A map of username -> player.
     */
    public Map<String, Player> getPlayerMap() {
        return playerMap;
    }

    /**
     * @return The collision manager.
     */
    public CollisionManager getCollisionManager() {
        return collisionManager;
    }

    /**
     * @return The serializer manager.
     */
    public GameSerializerManager getSerializerManager() {
        return serializerManager;
    }

    /**
     * @return The bot manager.
     */
    public BotManager getBotManager() {
        return botManager;
    }

    /**
     * @return The SQL connection pool.
     */
    public SqlConnectionPool getConnectionPool() {
        return connectionPool;
    }

    /**
     * @return The world economy manager.
     */
    public WorldEconomy getEconomy() {
        return economy;
    }

    /**
     * @return The dynamic space pool managing map instance space.
     */
    public DynamicMapSpacePool getDynamicMapSpacePool() {
        return dynamicMapSpacePool;
    }
}
