package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.DashboardMapRenderer;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.DefaultThreadFactory;

import java.net.InetSocketAddress;
import java.time.Clock;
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

    private final EventLoopGroup loops;

    private final Channel listener;

    private DashboardServer(EventLoopGroup loops, Channel listener) {
        this.loops = loops;
        this.listener = listener;
    }

    /**
     * Starts listening. When the address cannot be bound, nothing is left running.
     *
     * @param settings Settings that {@link DashboardSettings#validate} accepts.
     * @param snapshots Where the bots' state comes from.
     * @return The running listener.
     */
    public static DashboardServer start(DashboardSettings settings, BotDashboardSnapshots snapshots) {
        DashboardAuth auth = new DashboardAuth(settings.token(), new MemorySessions(Clock.systemUTC()),
                new SignInThrottle(Ticker.systemTicker()));
        DashboardRouter router = new DashboardRouter(auth, new StaticFiles("/dashboard"));
        new BotRoutes(snapshots, auth).addTo(router);
        new MapRoutes(DashboardMapRenderer.FOLDER).addTo(router);
        EventLoopGroup loops = new NioEventLoopGroup(THREADS, new DefaultThreadFactory("DashboardHttp", true));
        try {
            Channel listener = new ServerBootstrap().group(loops).channel(NioServerSocketChannel.class)
                    .childHandler(new DashboardChannelInitializer(router))
                    .bind(settings.bindAddress(), settings.port()).syncUninterruptibly().channel();
            return new DashboardServer(loops, listener);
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
     * Stops listening, closes every connection and ends the event loops.
     */
    @Override
    public void close() {
        listener.close().awaitUninterruptibly(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        stop(loops);
    }

    private static void stop(EventLoopGroup loops) {
        loops.shutdownGracefully(0, CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .awaitUninterruptibly(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
