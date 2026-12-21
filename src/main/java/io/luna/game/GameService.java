package io.luna.game;

import api.bot.GameCoroutineScope;
import com.google.common.util.concurrent.AbstractScheduledService;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.Service;
import io.luna.LunaContext;
import io.luna.game.event.Event;
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent;
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent;
import io.luna.game.event.impl.ServerStateChangedEvent.ServerShutdownEvent;
import io.luna.game.model.World;
import io.luna.game.model.mob.Player;
import io.luna.game.plugin.PluginBootstrap;
import io.luna.game.task.Task;
import io.luna.net.msg.out.SystemUpdateMessageWriter;
import io.luna.util.ExecutorUtils;
import io.luna.util.logging.LoggingConfigurationFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.util.concurrent.Uninterruptibles.awaitTerminationUninterruptibly;
import static org.apache.logging.log4j.util.Unbox.box;

/**
 * Main game loop service.
 *
 * <p>{@link GameService} owns the single "game thread" and executes the world tick at a fixed rate
 * (typically 600ms per tick). It also provides safe cross-thread scheduling utilities so other
 * threads (Netty, persistence workers, bot systems, etc.) can request work to run on the game thread.
 *
 * <h3>Responsibilities</h3>
 * <ul>
 *   <li>Bootstrap: load Kotlin plugins/scripts and start the {@link World}.</li>
 *   <li>Tick loop: run {@link World#process()} at a fixed cadence.</li>
 *   <li>Synchronization: drain {@link #syncTasks} to run queued logic on the game thread.</li>
 *   <li>Lifecycle: coordinate graceful shutdown and system updates.</li>
 *   <li>Utilities: provide {@link #sync(Supplier)} and {@link #submit(Supplier)} helpers.</li>
 * </ul>
 *
 * <p><strong>Threading model:</strong> All game state mutation should occur on the game thread.
 * Use {@link #sync(Runnable)} / {@link #sync(Supplier)} (or {@link #getGameExecutor()}) to marshal
 * logic onto the game thread from other threads.
 *
 * @author lare96
 */
public final class GameService extends AbstractScheduledService {

    /**
     * Executor that guarantees execution on the game thread.
     *
     * <p>If invoked from the game thread, the command runs immediately.
     * Otherwise the command is enqueued into {@link #syncTasks} and executed at the start of the next tick.
     */
    private final class GameServiceExecutor implements Executor {

        /**
         * Runs a command immediately on the game thread or queues it for game-thread execution.
         *
         * <p>Commands submitted from other threads are added to {@link GameService#syncTasks}. Commands submitted
         * from the game thread execute synchronously on the calling stack.
         *
         * @param command The command to execute on the game thread.
         */
        @Override
        public void execute(Runnable command) {
            boolean inline = Thread.currentThread() == thread;
            synchronized (submissionLock) {
                checkGameTaskAdmission(inline);
                if (!inline) {
                    syncTasks.add(command);
                    return;
                }
            }
            command.run();
        }
    }

    /**
     * Service listener that responds to lifecycle transitions of the underlying scheduled service.
     *
     * <p>Most "startup sequence" logic is performed when the service enters {@link State#RUNNING},
     * and shutdown coordination is handled when the service is stopping or terminated.
     */
    private final class GameServiceListener extends Service.Listener {

        /**
         * Initializes the world and completes the server startup sequence.
         *
         * <p>Loads plugins, runs pending synchronization tasks, starts the world, and waits for both
         * launch and ready event tasks before releasing {@link GameService#onlineLock}.
         */
        @Override
        public void running() {
            // Start the game world and run startup logic from Kotlin scripts.
            loadPlugins();
            runSynchronizationTasks();
            world.start();

            // Players won't be able to log in until startup tasks are complete, so it's fine to block the game thread.
            runKotlinTasks(ServerLaunchEvent::new, "Waiting for Kotlin startup tasks to complete...");

            // Runs once every launch listener is done, so that these tasks can rely on the world that they have set up.
            runSynchronizationTasks(); // Drain pending tasks again before server is ready.
            runKotlinTasks(ServerReadyEvent::new, "Waiting for Kotlin post-launch tasks to complete...");

            // Release the lock in LunaServer so networking can begin accepting logins.
            onlineLock.complete(null);
        }

        /**
         * Logs the start of a graceful service shutdown.
         *
         * @param from The service state before transitioning to stopping.
         */
        @Override
        public void stopping(State from) {
            // A request to terminate gracefully has been made.
            logger.fatal("Gracefully terminating Luna...");
        }

        /**
         * Logs successful service termination and exits the application with status {@code 0}.
         *
         * @param from The service state before termination.
         */
        @Override
        public void terminated(State from) {
            // The game thread was gracefully terminated.
            logger.fatal("The application will now exit.");
            System.exit(0);
        }

        /**
         * Logs an uncaught service failure and exits the application with status {@code 1}.
         *
         * @param from The service state before failure.
         * @param failure The exception responsible for the service failure.
         */
        @Override
        public void failed(State from, Throwable failure) {
            // An exception was thrown on the game thread.
            logger.fatal("Luna has been terminated because of an uncaught exception!", failure);
            System.exit(1);
        }

        /**
         * Initializes {@link PluginBootstrap}, which loads Kotlin plugins/scripts and prepares event listeners.
         *
         * <p>This is executed on the game thread as part of startup.
         */
        private void loadPlugins() {
            try {
                PluginBootstrap bootstrap = new PluginBootstrap(context);
                bootstrap.start();

                int pluginCount = context.getPlugins().getPluginCount();
                int scriptCount = context.getPlugins().getScriptCount();
                logger.info("{} Kotlin plugins containing {} scripts have been loaded.",
                        box(pluginCount), box(scriptCount));
            } catch (Exception e) {
                logger.fatal("Error loading plugins!", e);
                LoggingConfigurationFactory.shutdownLogging();
                System.exit(1);
            }
        }
    }

    /**
     * Async logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * Shared callback/worker drain budget, leaving time for saves within the shutdown hook's one-minute deadline.
     */
    private static final long SHUTDOWN_TASK_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(30);

    /**
     * Serializes submission with the shutdown admission boundaries, without executing work under the lock.
     */
    private final Object submissionLock = new Object();

    /**
     * Whether new general-purpose work may enter the owned pool.
     */
    private boolean acceptingAsyncTasks = true;

    /**
     * Whether new game-thread work may be admitted.
     */
    private boolean acceptingGameTasks = true;

    /**
     * Allows already-admitted callbacks to compose inline work and yield while the game thread finishes their drain.
     */
    private boolean drainingAcceptedTasks;

    /**
     * Queue of "synchronization tasks" to be executed on the game thread.
     *
     * <p>These tasks are drained at the beginning of each tick by {@link #runSynchronizationTasks()}.
     */
    private final Queue<Runnable> syncTasks = new ConcurrentLinkedQueue<>();

    /**
     * Queue of yielded coroutine continuations awaiting a game-thread execution batch.
     *
     * <p>The queue is drained by {@link #runYieldedTasks()} before synchronization tasks and world
     * processing. Its batch size is captured before execution to defer newly yielded continuations.
     */
    private final Queue<Runnable> yieldedTasks = new ConcurrentLinkedQueue<>();

    /**
     * Executor that marshals work onto the game thread via {@link #syncTasks}.
     */
    private final GameServiceExecutor gameExecutor;

    /**
     * Online gate used by {@link io.luna.LunaServer} to prevent accepting logins until startup is complete.
     *
     * <p>Completed when the game thread has started, plugins are loaded, and startup tasks have finished.
     */
    private final CompletableFuture<Void> onlineLock = new CompletableFuture<>();

    /**
     * Context handle (cache/world/plugins/etc.).
     */
    private final LunaContext context;

    /**
     * World state owned by this server instance.
     */
    private final World world;

    /**
     * General-purpose worker pool for low-overhead async tasks.
     *
     * <p>This pool is intentionally bounded/managed by {@link ExecutorUtils} to reduce attack surface for
     * untrusted workloads.
     */
    private final ExecutorService pool;

    /**
     * The game thread instance. Set during {@link #startUp()}.
     */
    private volatile Thread thread;

    /**
     * The world tick when the system update countdown ends, or {@code -1} if no update is scheduled.
     */
    private long systemUpdateTick = -1;

    /**
     * How long the ticks took.
     */
    private final TickTimes tickTimes = new TickTimes();

    /**
     * Creates a new {@link GameService} for the supplied {@link LunaContext}.
     *
     * @param context The server context.
     */
    public GameService(LunaContext context) {
        this.context = context;
        world = context.getWorld();
        pool = ExecutorUtils.threadPool(serviceName() + "Worker");
        gameExecutor = new GameServiceExecutor();
        addListener(new GameServiceListener(), MoreExecutors.directExecutor());
    }

    /**
     * Processes one scheduled game tick.
     *
     * <p>Delegates to {@link #process()}, which runs yielded continuations, synchronization tasks,
     * and world processing in that order.
     */
    @Override
    protected void runOneIteration() {
        process();
    }

    /**
     * Configures the fixed-rate game loop schedule.
     *
     * @return A scheduler with an initial delay and tick interval of 600 milliseconds.
     */
    @Override
    protected Scheduler scheduler() {
        // 600ms game tick cadence.
        return Scheduler.newFixedRateSchedule(600, 600, TimeUnit.MILLISECONDS);
    }

    /**
     * Records and names the thread executing the scheduled game service.
     *
     * <p>The current thread becomes the game thread used by {@link GameServiceExecutor} to
     * distinguish immediate execution from queued execution.
     */
    @Override
    protected void startUp() {
        thread = Thread.currentThread();
        thread.setName("GameThread");
    }

    /**
     * Attempts to shut down the game service gracefully.
     *
     * <p>Delegates to {@link #gracefulShutdown()} and logs any {@link Exception} thrown by the
     * shutdown sequence and lets the service fail when that sequence cannot complete.
     */
    @Override
    public void shutDown() throws Exception {
        try {
            gracefulShutdown();
        } catch (Exception e) {
            logger.fatal("Luna could not be terminated gracefully!", e);
            throw e;
        }
    }

    /**
     * Runs one full tick: synchronization stage + world processing stage.
     *
     * <p>Any exceptions thrown while processing are caught and logged so a single failure does not
     * permanently stall the tick loop.
     */
    private void process() {
        long start = System.nanoTime();
        try {
            // Drain tasks requested by other threads.
            runYieldedTasks();
            runSynchronizationTasks();

            // Run the main game loop.
            world.process();
        } catch (Throwable t) {
            logger.catching(t);
        } finally {
            tickTimes.add(System.nanoTime() - start);
        }
    }

    /**
     * Executes all pending synchronization tasks enqueued from other threads.
     *
     * <p>This is the mechanism that allows external threads to safely run logic on the main game thread:
     * tasks are added via {@link #sync(Supplier)} or {@link #getGameExecutor()} and executed here.
     */
    private void runSynchronizationTasks() {
        runSynchronizationTasks(Integer.MAX_VALUE);
    }

    /**
     * Runs at most the supplied number of callbacks, allowing shutdown to recheck its worker pools and deadline.
     */
    private void runSynchronizationTasks(int limit) {
        for (int completed = 0; completed < limit; completed++) {
            var runnable = syncTasks.poll();
            if (runnable == null) {
                break;
            }
            try {
                runnable.run();
            } catch (Exception e) {
                logger.catching(e);
            }
        }
    }

    /**
     * Runs one batch of yielded coroutine continuations on the game thread.
     *
     * <p>Processes at most the number of tasks queued at the beginning of the batch. Continuations
     * that yield again during execution are left for a later batch. Exceptions are logged so
     * individual task failures do not stop the remainder of the batch.
     */
    private void runYieldedTasks() {
        // Fix the batch size before executing anything. A continuation that yields
        // again must wait for the next tick.
        int batchSize = yieldedTasks.size();
        for (int i = 0; i < batchSize; i++) {
            Runnable task = yieldedTasks.poll();
            if (task == null) {
                break;
            }
            try {
                task.run();
            } catch (Exception e) {
                logger.catching(e);
            }
        }
    }

    /**
     * Dispatches a server-state event to Kotlin scripts and blocks until any asynchronous work completes.
     * <p>
     * This helper creates a temporary background pool, constructs an event (which carries the pool), posts it, and
     * then waits for all script-launched async tasks to finish.
     *
     * @param eventFunction Produces the event instance (given the temporary pool).
     * @param waitingMessage Log message printed while waiting.
     */
    private <E extends Event> void runKotlinTasks(Function<ExecutorService, E> eventFunction, String waitingMessage) {
        runKotlinTasks(eventFunction, waitingMessage, 0);
    }

    /**
     * Dispatches a lifecycle event, using the shared drain deadline for shutdown-owned workers.
     */
    private <E extends Event> void runKotlinTasks(Function<ExecutorService, E> eventFunction, String waitingMessage,
                                               long shutdownDeadline) {
        ExecutorService pool = ExecutorUtils.threadPool("BackgroundLoaderThread");
        E msg = eventFunction.apply(pool);
        try {
            context.getPlugins().post(msg);
        } finally {
            pool.shutdown();
        }
        logger.info(waitingMessage);
        if (msg instanceof ServerShutdownEvent) {
            awaitShutdownTasks(pool, shutdownDeadline - System.nanoTime());
        } else {
            awaitTerminationUninterruptibly(pool);
        }
    }

    /**
     * Waits for an owned shutdown pool while servicing its game-thread dependencies, without processing world ticks.
     * Interruption is restored after draining; a timeout fails shutdown instead of claiming that accepted work finished.
     */
    private void awaitShutdownTasks(ExecutorService executor, long timeoutNanos) {
        long deadline = System.nanoTime() + timeoutNanos;
        boolean interrupted = Thread.interrupted();
        try {
            while (!executor.isTerminated()) {
                runShutdownTasks();
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new IllegalStateException("Timed out draining shutdown workers: " + executor);
                }
                try {
                    executor.awaitTermination(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(10)),
                            TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            runShutdownTasks();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Pumps finite callback batches so accepted workers can finish and shutdown can check its deadline.
     */
    private void runShutdownTasks() {
        runYieldedTasks();
        runSynchronizationTasks(syncTasks.size());
    }

    /**
     * Closes worker admission atomically with submission, then finishes accepted workers and their callbacks.
     */
    private void finishAsyncTasks(long deadline) {
        synchronized (submissionLock) {
            acceptingAsyncTasks = false;
            pool.shutdown();
        }
        awaitShutdownTasks(pool, deadline - System.nanoTime());
    }

    /**
     * Closes external callback admission and finishes everything admitted before that boundary.
     * Nested inline work belongs to its accepted callback and cannot escape past the final snapshot.
     */
    private void finishGameTasks(long deadline) {
        synchronized (submissionLock) {
            acceptingGameTasks = false;
        }
        drainingAcceptedTasks = true;
        try {
            while (!yieldedTasks.isEmpty() || !syncTasks.isEmpty()) {
                if (System.nanoTime() - deadline >= 0) {
                    throw new IllegalStateException("Timed out draining admitted shutdown callbacks.");
                }
                runShutdownTasks();
            }
        } finally {
            drainingAcceptedTasks = false;
        }
    }

    /**
     * Checks callback admission while holding the submission lock.
     */
    private void checkGameTaskAdmission(boolean inline) {
        if (!acceptingGameTasks && !(inline && drainingAcceptedTasks)) {
            throw new RejectedExecutionException("Game-thread work is closed for shutdown.");
        }
    }

    /**
     * Performs a graceful shutdown sequence.
     *
     * <p>This method runs on the game thread, so player/world state can be manipulated without additional
     * synchronization. The sequence aims to:
     * <ul>
     *   <li>Stop coroutines and script activity</li>
     *   <li>Stop accepting new logins</li>
     *   <li>Persist all players</li>
     *   <li>Disconnect online players</li>
     *   <li>Close the cache and shutdown persistence services</li>
     *   <li>Drain general-purpose task pools</li>
     * </ul>
     *
     * <p>This method blocks until all critical shutdown steps complete.
     */
    private void gracefulShutdown() {
        var world = context.getWorld();
        var loginService = world.getLoginService();
        var logoutService = world.getLogoutService();
        long drainDeadline = System.nanoTime() + SHUTDOWN_TASK_TIMEOUT_NANOS;

        // Stop all coroutines.
        GameCoroutineScope.INSTANCE.shutdown();

        // Run last minute yielded tasks from Kotlin.
        runYieldedTasks();

        // Run last minute game tasks from other threads.
        runSynchronizationTasks();

        // Run shutdown code from Kotlin scripts, and wait for the asynchronous portions to complete.
        runKotlinTasks(ServerShutdownEvent::new, "Waiting for Kotlin shutdown tasks to complete...", drainDeadline);

        // Workers may still be waiting for game-thread callbacks; finish them before taking the final snapshot.
        finishAsyncTasks(drainDeadline);
        finishGameTasks(drainDeadline);

        // Close windows before the save, so items held in them (trade offers) are back in the inventory.
        for (Player player : world.getPlayers()) {
            try {
                player.getOverlays().closeWindows();
                if (player instanceof io.luna.game.model.mob.bot.Bot bot) api.bot.script.BotAim.logout(bot);
            } catch (Exception e) {
                logger.error("Issue preparing {} for the shutdown save.", player.getUsername(), e);
            }
        }

        // Save all players and wait for it to complete.
        world.getPersistenceService().saveAll(true).join();

        // Will stop any current and future logins/logouts.
        loginService.stopAsync().awaitTerminated();
        logoutService.stopAsync().awaitTerminated();

        // Close cache resource.
        context.getCache().close();
    }

    /**
     * Schedules a system update countdown and triggers a graceful shutdown after it completes.
     *
     * <p>This broadcasts a client system update timer to all online players and schedules a shutdown
     * slightly after the countdown finishes.
     *
     * @param ticks Countdown length in game ticks.
     */
    public void scheduleSystemUpdate(int ticks) {
        // Preliminary save of all players (fire-and-forget).
        var saveResult = world.getPersistenceService().saveAll();

        // Send out system update messages.
        systemUpdateTick = world.getCurrentTick() + ticks;
        for (Player player : world.getPlayers()) {
            sendSystemUpdate(player);
        }

        // Schedule a graceful shutdown once the system update timer completes.
        world.schedule(new Task(ticks + 5) {
            /**
             * Rechecks the preliminary save and requests service shutdown once it completes.
             *
             * <p>Repeats the check each game tick until the save finishes, then cancels this task.
             */
            @Override
            protected void execute() {
                setDelay(1);
                if (saveResult.isDone()) {
                    stopAsync();
                    cancel();
                }
            }
        });
    }

    /**
     * Sends the remaining system update countdown to a player, if an update is scheduled.
     *
     * @param player The player receiving the countdown.
     */
    public void sendSystemUpdate(Player player) {
        if (systemUpdateTick != -1) {
            // One tick keeps 0:00 visible while shutdown is pending; zero hides the timer.
            int ticks = (int) Math.max(1, systemUpdateTick - world.getCurrentTick());
            player.queue(new SystemUpdateMessageWriter(ticks));
        }
    }

    /**
     * Queues a yielded coroutine continuation for a future game-thread execution batch.
     *
     * <p>The continuation is not run immediately, even when submitted from the game thread.
     *
     * @param task The continuation to execute in a future yield batch.
     */
    public void yield(Runnable task) {
        synchronized (submissionLock) {
            checkGameTaskAdmission(Thread.currentThread() == thread);
            yieldedTasks.add(task);
        }
    }

    /**
     * Convenience overload for {@link #sync(Supplier)} when no return value is needed.
     *
     * @param t The task to run on the game thread.
     * @return A future completed when the task has run.
     */
    public CompletableFuture<Void> sync(Runnable t) {
        return sync(() -> {
            t.run();
            return null;
        });
    }

    /**
     * Queues work to run on the game thread and returns a {@link CompletableFuture} for its result.
     *
     * <p>If called from the game thread, the work is executed immediately (no queue hop).
     * Otherwise, it is enqueued and executed at the start of the next tick.
     *
     * <p>This is the preferred API for safely mutating game state from worker threads.
     *
     * @param s The supplier to execute on the game thread.
     * @return A future completed with the supplier's result.
     */
    public <T> CompletableFuture<T> sync(Supplier<T> s) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            gameExecutor.execute(() -> {
                try {
                    result.complete(s.get());
                } catch (Exception e) {
                    result.completeExceptionally(e);
                } catch (Error e) {
                    // Release waiting workers before preserving the existing fatal-error propagation.
                    result.completeExceptionally(e);
                    throw e;
                }
            });
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(e);
        }
        return result;
    }

    /**
     * Submits a result-bearing asynchronous task to the general-purpose pool.
     *
     * <p><strong>Warning:</strong> tasks may not execute immediately due to pool growth limits intended
     * to mitigate DoS-style workloads. For latency-sensitive tasks, use a dedicated pool from
     * {@link ExecutorUtils}.
     *
     * @param t The task to run.
     * @return A future completed with the task's result.
     */
    public <T> CompletableFuture<T> submit(Supplier<T> t) {
        synchronized (submissionLock) {
            if (!acceptingAsyncTasks) {
                throw new RejectedExecutionException("General-purpose work is closed for shutdown.");
            }
            return CompletableFuture.supplyAsync(t, pool);
        }
    }

    /**
     * Submits an asynchronous task to the general-purpose pool.
     * <p>
     * <strong>Warning:</strong> tasks may not execute immediately due to pool growth limits intended to mitigate
     * DoS-style workloads. For latency-sensitive tasks, use a dedicated pool.
     *
     * @param t The task to run.
     * @return A future completed when the task finishes.
     */
    public CompletableFuture<Void> submit(Runnable t) {
        return submit(() -> {
            t.run();
            return null;
        });
    }

    /**
     * @return The context instance.
     */
    public LunaContext getContext() {
        return context;
    }

    /**
     * Returns an {@link Executor} that guarantees execution on the game thread.
     * <p>
     * This can be used when you want "fire-and-forget" marshalling without the overhead of a {@link CompletableFuture}
     * (see {@link #sync(Supplier)}).
     *
     * @return The executor used to run or queue commands on the game thread.
     */
    public Executor getGameExecutor() {
        return gameExecutor;
    }

    /**
     * Returns the online lock that gates login acceptance until startup completes.
     *
     * @return The online lock future.
     */
    public CompletableFuture<Void> getOnlineLock() {
        return onlineLock;
    }

    /**
     * Returns the current game thread instance.
     *
     * @return The game thread.
     */
    public Thread getThread() {
        return thread;
    }

    /**
     * @return How long the ticks took, from the first of their work to the last.
     */
    public TickTimes getTickTimes() {
        return tickTimes;
    }
}
