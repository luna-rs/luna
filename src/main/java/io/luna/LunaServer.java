package io.luna;

import com.google.common.base.Stopwatch;
import com.google.common.util.concurrent.Service;
import com.google.common.util.concurrent.ServiceManager;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotInsights;
import engine.bot.dashboard.ServerMonitor;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ScanResult;
import io.luna.game.GameService;
import io.luna.game.cache.Cache;
import io.luna.game.cache.codec.ItemDefinitionDecoder;
import io.luna.game.cache.codec.MapDecoder;
import io.luna.game.cache.codec.NpcDefinitionDecoder;
import io.luna.game.cache.codec.ObjectDefinitionDecoder;
import io.luna.game.cache.codec.VarBitDefinitionDecoder;
import io.luna.game.cache.codec.VarpDefinitionDecoder;
import io.luna.game.cache.codec.WidgetDefinitionDecoder;
import io.luna.game.model.World;
import io.luna.game.persistence.BankPinCredential;
import io.luna.game.persistence.IpBanList;
import io.luna.game.persistence.UsernameMigration;
import io.luna.net.LunaChannelFilter;
import io.luna.net.LunaChannelInitializer;
import io.luna.net.dashboard.AdminAccounts;
import io.luna.net.dashboard.DashboardServer;
import io.luna.net.dashboard.DashboardSettings;
import io.luna.net.msg.GameMessageRepository;
import io.luna.net.websocket.WebSocketChannelInitializer;
import io.luna.net.websocket.WebSocketSettings;
import io.luna.util.ExecutorUtils;
import io.luna.util.parser.impl.AmmoDefinitionFileParser;
import io.luna.util.parser.impl.BossFileParser;
import io.luna.util.parser.impl.CombatSpellDefinitionFileParser;
import io.luna.util.parser.impl.EquipmentDefinitionFileParser;
import io.luna.util.parser.impl.EquipmentPoisonDefinitionFileParser;
import io.luna.util.parser.impl.ItemNicknameDefinitionFileParser;
import io.luna.util.parser.impl.MessageRepositoryFileParser;
import io.luna.util.parser.impl.MusicDefinitionFileParser;
import io.luna.util.parser.impl.NpcCombatDefinitionFileParser;
import io.luna.util.parser.impl.WantedItemDefinitionFileParser;
import io.luna.util.parser.impl.ItemEconomyDefinitionFileParser;
import io.luna.util.parser.impl.WeaponAnimationDefinitionFileParser;
import io.luna.util.parser.impl.WeaponSoundDefinitionFileParser;
import io.luna.util.parser.impl.WeaponDefinitionFileParser;
import io.luna.util.parser.impl.WeaponTypeDefinitionFileParser;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.ResourceLeakDetector;
import io.luna.util.logging.LoggingConfigurationFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Duration;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.google.common.util.concurrent.Uninterruptibles.awaitTerminationUninterruptibly;
import static org.apache.logging.log4j.util.Unbox.box;

/**
 * Startup orchestrator for the Luna server.
 * <p>
 * {@link LunaServer#init()} performs all initialization steps needed to accept logins:
 * <ol>
 *   <li>Scan the classpath for plugin/script metadata (ClassGraph)</li>
 *   <li>Open the 377 cache and launch cache decoders</li>
 *   <li>Run background "launch tasks" (parsers, bot name loading, repositories)</li>
 *   <li>Start core {@link Service}s (game loop + login/logout workers)</li>
 *   <li>Wait for the online lock (ensures game is ready to accept players)</li>
 *   <li>Bring the Netty network online and bind to the configured port</li>
 * </ol>
 * <p>
 * The classpath scan result is exposed via {@link #getClasspath()} while initialization is running (useful for
 * script loading / reflection-based registries).
 *
 * @author lare96
 */
public final class LunaServer {

    /**
     * Async logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * How long the shutdown hook waits for the graceful shutdown. That normally takes seconds, so this only matters
     * when the game thread is stuck.
     */
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofMinutes(1);

    /**
     * Owning context (cache/world/services/plugins).
     */
    private final LunaContext context;

    /**
     * Channel filter used by the Netty pipeline.
     */
    private LunaChannelFilter channelFilter;

    /**
     * Repository of message codecs/handlers (protocol).
     */
    private final GameMessageRepository messageRepository = new GameMessageRepository();

    /**
     * Classpath scan result. Non-null only during {@link #init()}.
     */
    private volatile ScanResult classpath;

    /**
     * The bot dashboard's listener, or {@code null} while it is disabled.
     */
    private DashboardServer dashboard;

    /**
     * Package-private constructor. Instances are owned by {@link LunaContext}.
     */
    LunaServer(LunaContext context) {
        this.context = context;
    }

    /**
     * Runs initialization. When this returns successfully, the server is online and accepting connections.
     *
     * @throws Exception If a fatal startup failure occurs.
     */
    public void init() throws Exception {
        // Checked before anything starts, since loading the world takes a while.
        Luna.settings().dashboard().validate(Luna.settings().game().port(), Luna.settings().game().webSocket(),
                Luna.settings().game().passwordStrength());
        FileChannel migrationLock = IpAddressMigration.lockWorld();
        try {
            startWorld(migrationLock);
        } catch (Exception | Error failure) {
            try {
                migrationLock.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private void startWorld(FileChannel migrationLock) throws Exception {
        var world = context.getWorld();
        UsernameMigration.run(world);
        world.getPersistenceService().recoverOnStartup();

        boolean production = !Luna.settings().game().betaMode();
        BankPinCredential.initialize(world, production);
        channelFilter = new LunaChannelFilter(IpBanList.load(world, production));
        try (ScanResult result = new ClassGraph().enableClassInfo().scan()) {
            classpath = result;
            Stopwatch launchTimer = Stopwatch.createStarted();

            initCache();
            initLaunchTasks();
            initServices();

            // Wait for the above to finish before bringing the network online.
            GameService game = context.getGame();
            game.getOnlineLock().join();

            // We're ready to accept logins.
            initNetwork();
            initShutdownHook(game, migrationLock);

            long elapsedTime = launchTimer.elapsed(TimeUnit.SECONDS);
            logger.info("Luna is now online on port {} (took {}s).",
                    box(Luna.settings().game().port()), box(elapsedTime));
        } finally {
            classpath = null;
        }
    }

    /**
     * Opens the cache and schedules cache decoders.
     *
     * @throws Exception If the cache cannot be opened or decoders fail to start.
     */
    private void initCache() throws Exception {
        Cache cache = context.getCache();
        cache.open();
        cache.runDecoders(context,
                new ObjectDefinitionDecoder(),
                new WidgetDefinitionDecoder(),
                new ItemDefinitionDecoder(),
                new NpcDefinitionDecoder(),
                new VarBitDefinitionDecoder(),
                new VarpDefinitionDecoder(),
                new MapDecoder());
        logger.info("The #377 cache has been loaded into memory.");
    }

    /**
     * Binds the desktop TCP listener and, when enabled, a separate browser WebSocket listener and the bot dashboard.
     * <p>
     * Resource leak detection level is configured via settings for debugging memory / ByteBuf leaks.
     * Both game listeners share the context, message repository, admission filter and event loops, and the
     * dashboard has its own event loops. Invalid WebSocket settings fail before binding; a bind failure closes any
     * listener already opened and shuts down its event loops so startup never leaves a partial game server running.
     *
     * @throws IllegalArgumentException If the optional listener configuration is invalid.
     * @throws IllegalStateException If either configured listener cannot be bound.
     */
    private void initNetwork() {
        ResourceLeakDetector.setLevel(Luna.settings().game().resourceLeakDetection());
        WebSocketSettings webSocket = Luna.settings().game().webSocket();
        webSocket.validate();
        if (webSocket.enabled() && webSocket.port() == Luna.settings().game().port()) {
            throw new IllegalArgumentException("Desktop TCP and WebSocket listeners require different ports.");
        }

        ServerBootstrap bootstrap = new ServerBootstrap();
        EventLoopGroup loopGroup = new NioEventLoopGroup();
        List<Channel> listeners = new ArrayList<>();
        try {
            bootstrap.group(loopGroup);
            bootstrap.channel(NioServerSocketChannel.class);
            bootstrap.childHandler(new LunaChannelInitializer(context, channelFilter, messageRepository));
            listeners.add(bootstrap.bind(Luna.settings().game().bindAddress(),
                    Luna.settings().game().port()).syncUninterruptibly().channel());
            if (webSocket.enabled()) {
                ServerBootstrap browser = bootstrap.clone().childHandler(
                        new WebSocketChannelInitializer(context, channelFilter, messageRepository, webSocket));
                listeners.add(browser.bind(webSocket.bindAddress(), webSocket.port()).syncUninterruptibly().channel());
                logger.info("Browser WebSocket listener ready at {}:{}{} (TLS may terminate at a trusted proxy).",
                        webSocket.bindAddress(), webSocket.port(), webSocket.path());
            }
            DashboardSettings dashboardSettings = Luna.settings().dashboard();
            if (dashboardSettings.enabled()) {
                startDashboard(dashboardSettings);
            }
        } catch (Exception failure) {
            listeners.forEach(channel -> channel.close().syncUninterruptibly());
            loopGroup.shutdownGracefully().syncUninterruptibly();
            throw new IllegalStateException("Unable to bind Luna's configured network listeners.", failure);
        }
    }

    /**
     * Gets ready to read bots on the game thread, then binds the bot dashboard.
     *
     * @param settings The validated settings of an enabled dashboard.
     */
    private void startDashboard(DashboardSettings settings) {
        World world = context.getWorld();
        ServerMonitor monitor = new ServerMonitor(world, context.getGame().getTickTimes());
        BotDashboardSnapshots snapshots =
                new BotDashboardSnapshots(world, context.getGame(), monitor::snapshot, settings.enabled());
        BotInsights insights = new BotInsights(world, context.getGame(), monitor::snapshot);
        context.getGame().sync(() -> {
            snapshots.start();
            insights.start();
        }).join();
        AdminAccounts accounts = new AdminAccounts(world.getPersistenceService()::loadSavedPlayer,
                world.getBots()::exists, Luna.settings().game().passwordStrength());
        dashboard = DashboardServer.start(settings, accounts, snapshots, insights, monitor, context.getCache());
        logger.info("Bot dashboard ready at {}:{} (TLS may terminate at a trusted proxy).",
                settings.bindAddress(), box(settings.port()));
    }

    /**
     * Adds a shutdown hook that runs the graceful shutdown when the JVM is stopped some other way, such as by Ctrl+C,
     * {@code kill} or closing the terminal, so that players are still saved. A shutdown that already started is waited
     * for.
     *
     * @param game The game service.
     * @param migrationLock The lock held until this server shuts down.
     */
    private void initShutdownHook(GameService game, FileChannel migrationLock) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // Only stop a running service: stopping a NEW one would run its exit listener here and hang the JVM.
            if (game.isRunning()) {
                game.stopAsync();
            }
            try {
                game.awaitTerminated(SHUTDOWN_TIMEOUT);
            } catch (TimeoutException e) {
                logger.fatal("The graceful shutdown did not finish within {}s, exiting anyway.",
                        box(SHUTDOWN_TIMEOUT.toSeconds()));
            } catch (IllegalStateException e) {
                // The game service failed, and its listener has logged why.
            }
            if (dashboard != null) {
                dashboard.close();
            }
            try {
                migrationLock.close();
            } catch (IOException e) {
                logger.warn("Could not close the IP migration lock.", e);
            }
            LoggingConfigurationFactory.shutdownLogging();
        }, "ShutdownHookThread"));
    }

    /**
     * Starts core {@link Service}s (game loop and world login/logout services) and waits until healthy.
     *
     * @throws InterruptedException If startup is interrupted.
     */
    private void initServices() throws InterruptedException {
        World world = context.getWorld();

        var gameService = context.getGame();
        var loginService = world.getLoginService();
        var logoutService = world.getLogoutService();

        var allServices = new ServiceManager(List.of(gameService, loginService, logoutService));
        allServices.startAsync().awaitHealthy();

        logger.info("All core services are now running.");
    }

    /**
     * Runs miscellaneous startup tasks in parallel and waits for completion.
     *
     * <p>This stage is intended for file parsing and other initialization that should finish before
     * players can safely interact with content.
     */
    private void initLaunchTasks() {
        List<Runnable> taskList = new ArrayList<>();
        taskList.add(new EquipmentDefinitionFileParser());
        taskList.add(new MessageRepositoryFileParser(messageRepository));
        taskList.add(new WeaponTypeDefinitionFileParser());
        taskList.add(new WeaponDefinitionFileParser());
        taskList.add(new NpcCombatDefinitionFileParser());
        taskList.add(new CombatSpellDefinitionFileParser());
        taskList.add(new AmmoDefinitionFileParser());
        taskList.add(new BossFileParser());
        taskList.add(new EquipmentPoisonDefinitionFileParser());
        taskList.add(new WeaponAnimationDefinitionFileParser());
        taskList.add(new WeaponSoundDefinitionFileParser());
        taskList.add(new ItemNicknameDefinitionFileParser());
        taskList.add(new WantedItemDefinitionFileParser());

        ExecutorService pool = ExecutorUtils.threadPool("BackgroundLoaderThread");
        for (Runnable task : taskList) {
            pool.execute(task);
        }

        int count = taskList.size();
        logger.info("Waiting for {} Java launch task(s) to complete...", box(count));

        pool.shutdown();
        awaitTerminationUninterruptibly(pool);
        context.getWorld().getBots().loadNames();
        context.getWorld().getBotManager().loadClans();

        // Wait for cache decoders after launch tasks (keeps startup ordering deterministic).
        context.getCache().waitForDecoders();
        new MusicDefinitionFileParser().run();
        new ItemEconomyDefinitionFileParser().run();
    }

    /**
     * @return The channel filter used by Netty.
     */
    public LunaChannelFilter getChannelFilter() {
        return channelFilter;
    }

    /**
     * @return The message repository (protocol definitions).
     */
    public GameMessageRepository getMessageRepository() {
        return messageRepository;
    }

    /**
     * Returns the classpath scan result used during initialization.
     *
     * @return The scan result (non-null only during {@link #init()}).
     * @throws NullPointerException If called outside initialization.
     */
    public ScanResult getClasspath() {
        if (classpath == null) {
            throw new NullPointerException("Only accessible while the server is initializing!");
        }
        return classpath;
    }
}
