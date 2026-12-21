package io.luna.net.dashboard;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotDetailSnapshot;
import engine.bot.dashboard.BotFleetSnapshot;
import engine.bot.dashboard.BotInsights;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Shows what the bots are doing, once or live.
 * <ul>
 *   <li>{@code GET /api/bots} answers with the current {@link BotFleetSnapshot}.</li>
 *   <li>{@code GET /api/bots/{username}} answers with the {@link BotDetailSnapshot} of one bot. That of a bot
 *   which is offline comes from its save.</li>
 *   <li>{@code GET /api/stream} stays open and sends a {@code fleet} event with each new fleet snapshot. With
 *   {@code ?watch=<username>} it also sends a {@code bot} event with each new snapshot of that bot, or an
 *   {@code offline} event in its place while the bot is not online.</li>
 * </ul>
 * Snapshots are only built for an open stream or a request. They are encoded on the dashboard's event loops, never on
 * the game thread.
 *
 * @author cbartram
 */
final class BotRoutes {

    private static final Logger logger = LogManager.getLogger();

    /**
     * How many streams may be open at once.
     */
    static final int MAXIMUM_STREAMS = 8;

    /**
     * How long a stream may be quiet.
     */
    static final int HEARTBEAT_SECONDS = 15;

    /**
     * How long a request waits for the game thread.
     */
    private static final int GAME_TIMEOUT_SECONDS = 2;

    /**
     * Sends new snapshots to one open stream.
     */
    private final class Viewer {

        private final EventStream stream;

        private final DashboardSession session;

        /**
         * The world tick of the last fleet sent, so that none is sent twice or after a newer one.
         */
        private long sentTick = -1;

        private Viewer(EventStream stream, DashboardSession session) {
            this.stream = stream;
            this.session = session;
        }

        /**
         * Follows the fleet until the stream closes.
         */
        private void watchFleet() {
            Consumer<BotFleetSnapshot> watcher = fleet -> stream.execute(() -> send(fleet));
            snapshots.watch(watcher);
            stream.onClose(() -> snapshots.unwatch(watcher));
            // The first event does not wait for the next snapshot. If the game does not answer, that one comes first.
            snapshots.current().thenAccept(watcher);
        }

        /**
         * Follows one bot until the stream closes.
         */
        private void watchBot(String username) {
            Consumer<Optional<BotDetailSnapshot>> watcher = bot -> stream.execute(() -> send(username, bot));
            snapshots.watch(username, watcher);
            stream.onClose(() -> snapshots.unwatch(username, watcher));
        }

        private void send(BotFleetSnapshot fleet) {
            endIfSignedOut();
            if (fleet.getTick() > sentTick && stream.send("fleet", json.getUnchecked(fleet))) {
                sentTick = fleet.getTick();
            }
        }

        private void send(String username, Optional<BotDetailSnapshot> bot) {
            endIfSignedOut();
            if (bot.isPresent()) {
                stream.send("bot", streamedBots.getUnchecked(bot.get()));
            } else {
                stream.send("offline", DashboardJson.encode(Map.of("username", username)));
            }
        }

        private void endIfSignedOut() {
            if (!auth.isSignedIn(session)) {
                stream.end();
            }
        }
    }

    private final BotDashboardSnapshots snapshots;

    private final BotInsights insights;

    private final DashboardAuth auth;

    private final AtomicInteger streams = new AtomicInteger();

    /**
     * The JSON of the last snapshots, so that every stream shares the work of encoding one. It tells snapshots apart by
     * identity, and has room for the fleet and a bot for each stream.
     */
    private final LoadingCache<Object, byte[]> json = CacheBuilder.newBuilder().weakKeys()
            .maximumSize(MAXIMUM_STREAMS + 1).build(CacheLoader.from(DashboardJson::encode));

    /**
     * The same for the bots as the streams send them.
     */
    private final LoadingCache<BotDetailSnapshot, byte[]> streamedBots = CacheBuilder.newBuilder().weakKeys()
            .maximumSize(MAXIMUM_STREAMS).build(CacheLoader.from(bot -> DashboardJson.encode(bot.forStream())));

    /**
     * @param snapshots Where the state of the bots that are online comes from.
     * @param insights Where that of the others comes from.
     * @param auth Tells when the session of an open stream has ended.
     */
    BotRoutes(BotDashboardSnapshots snapshots, BotInsights insights, DashboardAuth auth) {
        this.snapshots = snapshots;
        this.insights = insights;
        this.auth = auth;
    }

    /**
     * Adds these routes to the route table.
     */
    void addTo(DashboardRouter router) {
        router.signedIn(HttpMethod.GET, "/api/bots", this::fleet);
        router.signedIn(HttpMethod.GET, "/api/bots/{username}", this::bot);
        router.signedIn(HttpMethod.GET, "/api/stream", this::stream);
    }

    private void fleet(DashboardExchange exchange) {
        answer(exchange, snapshots.current(), fleet -> exchange.json(HttpResponseStatus.OK, json.getUnchecked(fleet)));
    }

    private void bot(DashboardExchange exchange) {
        String username = exchange.pathParameter("username");
        var found = snapshots.detail(username).thenCompose(online ->
                online.isPresent() ? CompletableFuture.completedFuture(online) : insights.saved(username));
        answer(exchange, found, bot -> {
            if (bot.isPresent()) {
                exchange.json(HttpResponseStatus.OK, json.getUnchecked(bot.get()));
            } else {
                exchange.error(HttpResponseStatus.NOT_FOUND, "There is no bot of that name.");
            }
        });
    }

    /**
     * Answers a request once the game thread has built its snapshot, or tells the browser that it did not.
     *
     * @param snapshot The snapshot, whose future belongs to this request alone.
     * @param show Answers with the snapshot.
     */
    static <T> void answer(DashboardExchange exchange, CompletableFuture<T> snapshot, Consumer<T> show) {
        snapshot.orTimeout(GAME_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenCompleteAsync((built, failure) -> {
            if (failure == null) {
                show.accept(built);
                return;
            }
            Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
            // The game thread takes no more work while the server shuts down.
            if (!(cause instanceof TimeoutException) && !(cause instanceof RejectedExecutionException)) {
                logger.error("The bots could not be read for the dashboard.", cause);
            }
            exchange.error(HttpResponseStatus.SERVICE_UNAVAILABLE, "The game is not answering. Try again.");
        }, exchange.executor());
    }

    private void stream(DashboardExchange exchange) {
        if (streams.incrementAndGet() > MAXIMUM_STREAMS) {
            streams.decrementAndGet();
            exchange.error(HttpResponseStatus.SERVICE_UNAVAILABLE, "Too many dashboards are open.");
            return;
        }
        EventStream stream = exchange.stream();
        stream.onClose(streams::decrementAndGet);
        Viewer viewer = new Viewer(stream, exchange.session());
        stream.heartbeat(HEARTBEAT_SECONDS, viewer::endIfSignedOut);
        String username = exchange.queryParameter("watch");
        if (username != null) {
            viewer.watchBot(username);
        }
        viewer.watchFleet();
    }
}
