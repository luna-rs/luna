package io.luna.net.msg.in;

import io.luna.game.event.impl.WalkingEvent;
import io.luna.game.event.impl.WalkingEvent.WalkingOrigin;
import io.luna.game.model.Direction;
import io.luna.game.model.Position;
import io.luna.game.model.collision.CollisionManager;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.movement.ClickRouteQueue;
import io.luna.game.model.mob.movement.WalkingNavigator;
import io.luna.game.model.mob.movement.WalkingQueue.PlannedPath;
import io.luna.game.model.path.route.RouteFinder;
import io.luna.net.codec.ByteMessage;
import io.luna.net.codec.ByteOrder;
import io.luna.net.codec.ValueType;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A {@link GameMessageReader} implementation that intercepts player movement data when performing minimap, yellow,
 * and red clicks.
 *
 * @author lare96
 */
public final class WalkingMessageReader extends GameMessageReader<WalkingEvent> {

    /**
     * The maximum number of compressed route points sent by the native client.
     */
    private static final int MAX_WAYPOINTS = 25;

    /**
     * The width and length of the client's loaded scene, in tiles.
     */
    private static final int SCENE_SIZE = 104;

    /**
     * The route finder and its reusable buffers on each pathfinding worker.
     */
    private static final ThreadLocal<RouteFinder> ROUTE_FINDER = ThreadLocal.withInitial(RouteFinder::new);

    /**
     * The maximum expanded route length, including movement retraced within the loaded scene.
     */
    private static final int MAX_ROUTE_STEPS = SCENE_SIZE * SCENE_SIZE;

    /**
     * Limits live work on each packet. Longer detours can be searched on a worker.
     */
    private static final int MAX_IMMEDIATE_STEPS = SCENE_SIZE * 2;

    /**
     * A deferred click that cannot start or finish within four ticks is stale.
     */
    private static final int CLICK_LIFETIME_TICKS = 4;

    /**
     * Describes whether validation accepted a route or needs a scene search.
     *
     * @author lare96
     */
    private enum Outcome {
        REJECTED,
        READY,
        DEFERRED
    }

    @Override
    public WalkingEvent decode(Player player, GameMessage msg) {
        int opcode = msg.getOpcode();
        int size = msg.getSize();
        ByteMessage payload = msg.getPayload();

        if (opcode == 213) { // Minimap click.
            size -= 14;
        } else if (opcode == 28) { // Yellow <x> click.
        } else if (opcode == 247) { // Red <x> click.
        }

        checkArgument(size >= 5 && (size - 5) % 2 == 0 && size <= MAX_WAYPOINTS * 2 + 3,
                "Invalid walking packet size: %s", size);
        int pathSize = (size - 5) / 2;
        Deque<Position> steps = new ArrayDeque<>(pathSize + 1);
        int plane = player.getZ();

        int firstStepX = payload.getShort(ByteOrder.LITTLE, ValueType.ADD);
        boolean ctrlHeld = payload.get() == 1;
        int firstStepY = payload.getShort(ByteOrder.LITTLE, ValueType.ADD);
        steps.add(new Position(firstStepX, firstStepY, plane));
        for (int i = 0; i < pathSize; i++) {
            int offsetX = payload.get();
            int offsetY = payload.get();
            steps.add(new Position(firstStepX + offsetX, firstStepY + offsetY, plane));
        }
        return new WalkingEvent(player, steps, WalkingOrigin.forOpcode(opcode), ctrlHeld);
    }

    @Override
    public boolean validate(Player player, WalkingEvent event) {
        return prepare(player, event) == Outcome.READY;
    }

    @Override
    protected void processEvent(Player player, WalkingEvent event, boolean trackActivity) {
        Outcome outcome = prepare(player, event);
        if (outcome == Outcome.READY) {
            player.getWalking().discardClickRoute();
            dispatchValidatedEvent(player, event, trackActivity);
        } else if (outcome == Outcome.DEFERRED) {
            Position region = player.getLastRegion();
            var target = new ClickRouteQueue.Target(player.getClient(), region, event.getSteps().getLast());
            enqueueSearch(player, event, target, trackActivity,
                    player.getWorld().getCurrentTick() + CLICK_LIFETIME_TICKS);
        }
    }

    /**
     * Validates the packet and tries both ways of preparing a route immediately.
     */
    private Outcome prepare(Player player, WalkingEvent event) {
        // Check if we're movement or action locked, or if no steps were recorded.
        if (player.isActionLocked() || player.getWalking().isLocked() || event.getSteps().isEmpty() ||
                event.getSteps().size() > MAX_WAYPOINTS) {
            return Outcome.REJECTED;
        }

        // If we're immobilized, short-circuit here.
        if (player.getStatus().isImmobilized()) {
            player.sendMessage("A magical force prevents you from moving.");
            if(event.getOrigin() != WalkingOrigin.INTERACTION) {
                return Outcome.REJECTED;
            }
            // Clear steps either way, so InteractionAction can proceed (if we're in range).
            event.getSteps().clear();
        }

        // A packet contains compressed corners, not the client's starting position. After a teleport its first
        // corner can still belong to the old scene. Never join that route through unloaded tiles or walls.
        Position region = player.getLastRegion();
        Position start = player.getPosition();
        if (region == null || !insideScene(start, region)) {
            return Outcome.REJECTED;
        }
        boolean noclip = player.isDebugNoclipEnabled();
        int plane = player.getZ();
        for (Position waypoint : event.getSteps()) {
            if (waypoint.getZ() != plane || !insideScene(waypoint, region)) {
                return Outcome.REJECTED;
            }
        }

        var accepts = liveSteps(player, region, noclip);
        var walking = player.getWalking();
        var planned = noclip || event.getOrigin() == WalkingOrigin.INTERACTION
                ? walking.planPath(event.getSteps(), noclip, MAX_ROUTE_STEPS, accepts)
                : planClick(player, start, event.getSteps().getLast(), event.getSteps(), MAX_IMMEDIATE_STEPS, accepts);
        if (planned.isEmpty()) {
            return noclip || event.getOrigin() == WalkingOrigin.INTERACTION ? Outcome.REJECTED : Outcome.DEFERRED;
        }
        event.setPlannedPath(planned.get());
        return Outcome.READY;
    }

    /**
     * Tries a direct route first, then joins the valid remainder of the supplied route.
     * A join onto the tile the player just left is deferred so the server can make a fresh route.
     */
    private static Optional<PlannedPath> planClick(Player player, Position start, Position target,
                                                   Collection<Position> path, int maxSteps,
                                                   BiPredicate<Position, Position> accepts) {
        var walking = player.getWalking();
        var direct = walking.planPathFromCurrent(List.of(target), MAX_IMMEDIATE_STEPS, accepts);
        if (direct.isPresent() || path.size() < 2) {
            return direct;
        }

        List<Position> corners = List.copyOf(path);
        int first = 0;
        for (int index = 1; index < corners.size(); index++) {
            if (onSegment(start, corners.get(index - 1), corners.get(index))) {
                first = index;
            }
        }
        return walking.planPathFromCurrent(corners.subList(first, corners.size()), maxSteps, (from, to) ->
                (!from.equals(start) || !walking.isBackwardJoin(to, target)) && accepts.test(from, to));
    }

    /**
     * Checks for an exact match on a straight or diagonal segment of a compressed route.
     */
    private static boolean onSegment(Position point, Position from, Position to) {
        int dx = to.getX() - from.getX();
        int dy = to.getY() - from.getY();
        int px = point.getX() - from.getX();
        int py = point.getY() - from.getY();
        return px >= Math.min(0, dx) && px <= Math.max(0, dx) &&
                py >= Math.min(0, dy) && py <= Math.max(0, dy) && dx * py == dy * px;
    }

    /**
     * Keeps the newest click pending until a pathfinding worker has time to search the loaded scene.
     */
    private void enqueueSearch(Player player, WalkingEvent event, ClickRouteQueue.Target target,
                               boolean trackActivity, long expires) {
        player.getWalking().clickRoutes().submit(target,
                () -> isCurrent(player, target, expires),
                () -> searchScene(player, target),
                result -> finishSearch(player, event, target, trackActivity, expires, result));
    }

    /**
     * Sends immutable route inputs and snapshot collision access to the pathfinding worker.
     */
    private static CompletableFuture<ClickRouteQueue.Result> searchScene(
            Player player, ClickRouteQueue.Target target) {
        Position start = player.getPosition();
        Position region = target.region();
        int baseX = start.getX() - start.getLocalX(region);
        int baseY = start.getY() - start.getLocalY(region);
        int size = player.size();
        var strategy = player.getRouteStrategy();
        CollisionManager collision = player.getWorld().getCollisionManager();
        return WalkingNavigator.tryFindClickRoute(() -> new ClickRouteQueue.Result(start,
                ROUTE_FINDER.get().findInScene(collision.view(true), start, target.tile(), baseX, baseY,
                        SCENE_SIZE, size, strategy)));
    }

    /**
     * Applies a worker result on the game thread. If the player has walked on, rejoin the route from their current
     * tile. A genuinely stale result may be retried while the click is still current.
     */
    private void finishSearch(Player player, WalkingEvent event, ClickRouteQueue.Target target, boolean trackActivity,
                              long expires, ClickRouteQueue.Result result) {
        Position current = player.getPosition();
        boolean moved = !current.equals(result.start());
        var route = result.route();
        var accepts = liveSteps(player, target.region(), false);
        Optional<PlannedPath> planned = Optional.empty();
        if (route.isSuccess()) {
            if (moved) {
                var corners = new ArrayList<Position>(route.getWaypoints().size() + 1);
                corners.add(result.start());
                corners.addAll(route.getWaypoints());
                planned = planClick(player, current, target.tile(), corners, MAX_ROUTE_STEPS, accepts);
            } else {
                planned = player.getWalking().planPathFromCurrent(route.getWaypoints(), MAX_ROUTE_STEPS, accepts);
            }
        }
        if (!route.isSuccess()) {
            // Snapshot collision may have changed while the worker was searching.
            planned = player.getWalking().planPathFromCurrent(List.of(target.tile()), MAX_IMMEDIATE_STEPS, accepts);
        }
        if (planned.isEmpty()) {
            if (moved || route.isSuccess()) {
                enqueueSearch(player, event, target, trackActivity, expires);
            }
            return;
        }
        event.setPlannedPath(planned.get());
        dispatchValidatedEvent(player, event, trackActivity);
    }

    /**
     * Checks that a deferred click still belongs to the active connection and loaded scene.
     */
    private static boolean isCurrent(Player player, ClickRouteQueue.Target target, long expires) {
        Position current = player.getPosition();
        return player.getClient() == target.client() && (target.client() == null || !target.client().isPendingLogout()) &&
                target.region().equals(player.getLastRegion()) &&
                current.getZ() == target.tile().getZ() && insideScene(current, target.region()) &&
                player.getWorld().getCurrentTick() <= expires && !player.getWalking().isLocked() &&
                !player.getStatus().isImmobilized() && !player.getStatus().isStunned() &&
                !player.isDebugNoclipEnabled() && !player.isActionLocked();
    }

    /**
     * Checks each step against live collision and the loaded scene.
     */
    private static BiPredicate<Position, Position> liveSteps(Player player, Position region, boolean noclip) {
        CollisionManager collision = player.getWorld().getCollisionManager();
        var type = player.getType();
        int size = player.size();
        var strategy = player.getRouteStrategy();
        return (from, to) -> insideScene(to, region) && (noclip ||
                collision.traversable(from, type, Direction.between(from, to), size, strategy));
    }

    /**
     * Checks that a route point belongs to the scene most recently sent to the client.
     *
     * @param position The route point.
     * @param region The client's scene base.
     * @return Whether the point is inside the loaded scene.
     */
    private static boolean insideScene(Position position, Position region) {
        int x = position.getLocalX(region);
        int y = position.getLocalY(region);
        return x >= 0 && x < SCENE_SIZE && y >= 0 && y < SCENE_SIZE;
    }

    @Override
    public void handle(Player player, WalkingEvent event) {
        // Only interrupt actions for non-interaction clicks.
        player.getOverlays().closeWindows(event.getOrigin() != WalkingOrigin.INTERACTION);
    }
}
