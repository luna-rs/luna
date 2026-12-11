package io.luna.game.model.mob.movement;

import io.luna.game.model.Position;
import io.luna.game.model.path.route.Route;
import io.luna.net.client.GameClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Retains the latest client detour while one scene search is in flight. Accessed on the game thread.
 *
 * @author lare96
 */
public final class ClickRouteQueue {

    /**
     * The destination and scene for which an in-flight search may satisfy a newer click.
     *
     * @author lare96
     */
    public record Target(GameClient client, Position region, Position tile) {}

    /**
     * A background route and the authoritative tile it was searched from.
     *
     * @author lare96
     */
    public record Result(Position start, Route route) {}

    /**
     * The game-thread operations for the newest click that still needs a route.
     *
     * @author lare96
     */
    private record Request(Target target, BooleanSupplier stillValid, Supplier<CompletableFuture<Result>> search,
                           Consumer<Result> complete) {}

    private static final Logger logger = LogManager.getLogger();

    private Request pending;
    private Target searchingFor;
    private CompletableFuture<Result> inFlight;

    /**
     * Replaces the pending click. An in-flight search for the same target may finish for the new click.
     *
     * @param target The client, scene and endpoint.
     * @param stillValid Checks whether the click can still be applied.
     * @param search Starts a worker search, or returns {@code null} if all search slots are busy.
     * @param complete Handles the result on the game thread.
     */
    public void submit(Target target, BooleanSupplier stillValid, Supplier<CompletableFuture<Result>> search,
                       Consumer<Result> complete) {
        pending = new Request(target, stillValid, search, complete);
    }

    /**
     * Invalidates both the pending click and the result of any running search.
     */
    public void clear() {
        pending = null;
        searchingFor = null;
    }

    /**
     * Consumes a completed search and starts at most one search for the latest click.
     */
    void process() {
        if (pending != null && !pending.stillValid().getAsBoolean()) {
            clear();
        }
        if (inFlight != null) {
            if (!inFlight.isDone()) {
                return;
            }
            var done = inFlight;
            Target target = searchingFor;
            inFlight = null;
            searchingFor = null;
            if (pending != null && pending.target().equals(target)) {
                Request finished = pending;
                pending = null;
                Result result;
                try {
                    result = done.join();
                } catch (CompletionException e) {
                    logger.warn("Could not compute a click route to {}.", target.tile(), e.getCause());
                    return;
                }
                finished.complete().accept(result);
            }
        }
        if (pending != null) {
            inFlight = pending.search().get();
            if (inFlight != null) {
                searchingFor = pending.target();
            }
        }
    }
}
