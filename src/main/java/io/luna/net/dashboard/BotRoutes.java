package io.luna.net.dashboard;

import engine.bot.dashboard.BotDashboardSnapshots;
import engine.bot.dashboard.BotFleetSnapshot;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
 *   <li>{@code GET /api/stream} stays open and sends a {@code fleet} event with each new one.</li>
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
     * Sends the fleet to one open stream.
     */
    private final class FleetWatcher implements Consumer<BotFleetSnapshot> {

        private final EventStream stream;

        private final DashboardSession session;

        /**
         * The world tick of the last snapshot sent, so that none is sent twice or after a newer one.
         */
        private long sentTick = -1;

        private FleetWatcher(EventStream stream, DashboardSession session) {
            this.stream = stream;
            this.session = session;
        }

        /**
         * Takes a new snapshot from the game thread.
         */
        @Override
        public void accept(BotFleetSnapshot fleet) {
            stream.execute(() -> send(fleet));
        }

        private void send(BotFleetSnapshot fleet) {
            if (endIfSignedOut() || fleet.getTick() <= sentTick) {
                return;
            }
            if (stream.send("fleet", encode(fleet))) {
                sentTick = fleet.getTick();
            }
        }

        private boolean endIfSignedOut() {
            if (auth.isSignedIn(session)) {
                return false;
            }
            stream.end();
            return true;
        }
    }

    /**
     * A snapshot and its JSON.
     */
    private record Encoded(BotFleetSnapshot fleet, byte[] json) {
    }

    private final BotDashboardSnapshots snapshots;

    private final DashboardAuth auth;

    private final AtomicInteger streams = new AtomicInteger();

    /**
     * The last snapshot that was encoded, so that every stream shares the work.
     */
    private Encoded encoded;

    /**
     * @param snapshots Where the bots' state comes from.
     * @param auth Tells when the session of an open stream has ended.
     */
    BotRoutes(BotDashboardSnapshots snapshots, DashboardAuth auth) {
        this.snapshots = snapshots;
        this.auth = auth;
    }

    /**
     * Adds these routes to the route table.
     */
    void addTo(DashboardRouter router) {
        router.signedIn(HttpMethod.GET, "/api/bots", this::fleet);
        router.signedIn(HttpMethod.GET, "/api/stream", this::stream);
    }

    private void fleet(DashboardExchange exchange) {
        snapshots.current().orTimeout(GAME_TIMEOUT_SECONDS, TimeUnit.SECONDS).whenCompleteAsync((fleet, failure) -> {
            if (failure == null) {
                exchange.json(HttpResponseStatus.OK, encode(fleet));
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
        FleetWatcher watcher = new FleetWatcher(stream, exchange.session());
        snapshots.watch(watcher);
        stream.onClose(() -> {
            snapshots.unwatch(watcher);
            streams.decrementAndGet();
        });
        stream.heartbeat(HEARTBEAT_SECONDS, watcher::endIfSignedOut);
        // The first event does not wait for the next snapshot. If the game does not answer, that one comes first.
        snapshots.current().thenAccept(watcher);
    }

    private synchronized byte[] encode(BotFleetSnapshot fleet) {
        if (encoded == null || encoded.fleet != fleet) {
            encoded = new Encoded(fleet, DashboardJson.encode(fleet));
        }
        return encoded.json;
    }
}
