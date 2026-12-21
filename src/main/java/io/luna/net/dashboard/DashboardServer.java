package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotInsights;
import engine.bot.dashboard.DashboardMapRenderer;
import engine.bot.dashboard.ServerMonitor;
import io.luna.game.cache.Cache;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The bot dashboard's HTTP listener. It runs on its own event loops, so a busy page never holds up a player.
 *
 * @author cbartram
 */
public final class DashboardServer implements AutoCloseable {

    /**
     * How many threads serve the dashboard. A few admins use it at a time.
     */
    private static final int THREADS = 2;

    /**
     * How long closing waits for the event loops.
     */
    private static final int CLOSE_TIMEOUT_SECONDS = 3;

    /**
     * How many sign ins with an account may wait for the one that is being checked.
     */
    private static final int WAITING_SIGN_INS = 16;

    private final EventLoopGroup loops;

    private final ExecutorService accountWorker;

    private final ExecutorService iconWorker;

    private final BotInsights insights;

    private final Channel listener;

    private DashboardServer(EventLoopGroup loops, ExecutorService accountWorker, ExecutorService iconWorker,
                            BotInsights insights, Channel listener) {
        this.loops = loops;
        this.accountWorker = accountWorker;
        this.iconWorker = iconWorker;
        this.insights = insights;
        this.listener = listener;
    }

    /**
     * Starts listening. When the address cannot be bound, nothing is left running.
     *
     * @param settings Settings that {@link DashboardSettings#validate} accepts.
     * @param accounts Decides which game accounts may sign in.
     * @param snapshots Where the bots' state comes from.
     * @param insights Where everything else about the bots comes from. It is closed with the listener.
     * @param monitor Measures the server's load for as long as the listener runs.
     * @param cache The open game cache, which icons are drawn from.
     * @return The running listener.
     */
    public static DashboardServer start(DashboardSettings settings, AdminAccounts accounts,
                                        BotDashboardSnapshots snapshots, BotInsights insights, ServerMonitor monitor,
                                        Cache cache) {
        // The workers' threads only start with their first task, so a failed bind has none to end.
        ExecutorService accountWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(WAITING_SIGN_INS), new DefaultThreadFactory("DashboardHttpSignIn", true));
        ExecutorService iconWorker =
                Executors.newSingleThreadExecutor(new DefaultThreadFactory("DashboardHttpIcons", true));
        DashboardAuth auth = new DashboardAuth(settings, accounts, new MemorySessions(Clock.systemUTC()),
                Ticker.systemTicker(), accountWorker);
        DashboardRouter router = new DashboardRouter(auth, new StaticFiles("/dashboard"));
        new BotRoutes(snapshots, insights, auth).addTo(router);
        new InsightRoutes(insights).addTo(router);
        new MapRoutes(DashboardMapRenderer.FOLDER).addTo(router);
        new IconRoutes(cache, iconWorker).addTo(router);
        EventLoopGroup loops = new NioEventLoopGroup(THREADS, new DefaultThreadFactory("DashboardHttp", true));
        try {
            Channel listener = new ServerBootstrap().group(loops).channel(NioServerSocketChannel.class)
                    .childHandler(new DashboardChannelInitializer(router))
                    .bind(settings.bindAddress(), settings.port()).syncUninterruptibly().channel();
            loops.scheduleAtFixedRate(monitor::sample, ServerMonitor.SAMPLE_SECONDS, ServerMonitor.SAMPLE_SECONDS,
                    TimeUnit.SECONDS);
            return new DashboardServer(loops, accountWorker, iconWorker, insights, listener);
        } catch (Throwable failure) {
            stop(loops);
            throw failure;
        }
    }

    /**
     * @return The address the dashboard listens on.
     */
    public InetSocketAddress address() {
        return (InetSocketAddress) listener.localAddress();
    }

    /**
     * Stops listening, closes every connection and ends the threads.
     */
    @Override
    public void close() {
        listener.close().awaitUninterruptibly(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        accountWorker.shutdownNow();
        iconWorker.shutdownNow();
        stop(loops);
        insights.close();
    }

    private static void stop(EventLoopGroup loops) {
        loops.shutdownGracefully(0, CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .awaitUninterruptibly(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
