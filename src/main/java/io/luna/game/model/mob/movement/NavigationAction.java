package io.luna.game.model.mob.movement;

import io.luna.game.action.Action;
import io.luna.game.action.ActionType;
import io.luna.game.model.Entity;
import io.luna.game.model.Locatable;
import io.luna.game.model.Position;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.interact.InteractionType;
import io.luna.game.model.object.GameObject;
import io.luna.game.model.path.route.RoutePathfinder;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * An action that processes a {@link NavigationRequest} for a {@link Mob}.
 * <p>
 * This action is responsible for moving a mob toward its requested target, re-pathing when continuous tracking is
 * enabled, cancelling stale pathfinding futures, and completing the request's pending result future when navigation
 * finishes.
 * Immobilization pauses movement and discards pending paths while retaining the navigation request for resumption.
 * One-shot requests already in reach may still finish without moving.
 *
 * @author lare96
 */
final class NavigationAction extends Action<Mob> {

    /**
     * The mob processing this navigation action.
     */
    private final Mob mob;

    /**
     * The navigation request being processed.
     */
    private final NavigationRequest request;

    /**
     * The walking navigator used to compute and submit paths.
     */
    private final WalkingNavigator navigator;

    /**
     * Whether the navigation target is a mob.
     */
    private final boolean isTargetMob;

    /**
     * The last absolute target position this action attempted to path toward.
     * <p>
     * This is used by continuous requests to detect when a moving target has changed position and requires
     * re-pathing.
     */
    private Position lastPosition;

    /**
     * The currently active pathfinding future.
     * <p>
     * This future is cancelled when a target moves, when the mob reaches the target, or when a newer path request
     * replaces it.
     */
    private CompletableFuture<Void> current;

    /**
     * The bounded walking journey for a destination beyond the local route finder's range.
     */
    private BoundedJourney journey;

    /**
     * The final result that will be completed on the navigation request.
     */
    private NavigationResult result;

    /**
     * Whether this action reached the target at least once.
     * <p>
     * Continuous requests may reach the target and keep tracking afterward, so this flag preserves successful reach
     * state even if the action finishes later.
     */
    private boolean reachedOnce;

    /**
     * Creates a new {@link NavigationAction}.
     *
     * @param mob The mob processing the navigation request.
     * @param request The navigation request to process.
     */
    public NavigationAction(Mob mob, NavigationRequest request) {
        super(mob, ActionType.WEAK);
        this.mob = mob;
        this.request = request;
        navigator = mob.getNavigator();
        isTargetMob = request.getTarget() instanceof Mob;
    }

    @Override
    public boolean run() {
        Position sourcePos = mob.getPosition();
        Locatable target = request.getTarget();
        Position targetPos = target.abs();

        if (target instanceof Mob targetMob && (!targetMob.isAlive() || !sourcePos.isViewable(targetPos))) {
            // Stop tracking dead or out-of-view players and NPCs, including one-shot requests.
            reachedOnce = false;
            result = NavigationResult.DIDNT_REACH;
            if (current != null || journey != null) {
                cancelCurrent();
            } else {
                navigator.discardPaths();
            }
            mob.getWalking().clear();
            return true;
        }

        if ((!isTargetMob && sourcePos.computeLongestDistance(targetPos) >= 15 && request.isContinuous()) ||
                request.getPending().isCancelled()) {
            result = NavigationResult.DIDNT_REACH;
            return true;
        }

        if (isTargetMob) {
            // Interact with target if a mob.
            mob.interact((Mob) target);
        }

        boolean reached = world.getCollisionManager().reached(mob, target, request.getPolicy());
        boolean targetChanged = !targetPos.equals(lastPosition);

        if (mob.getStatus().isImmobilized()) {
            if (current != null || journey != null) {
                cancelCurrent();
            } else {
                navigator.discardPaths();
            }
            mob.getWalking().clear();
            if (reached) {
                reachedOnce = true;
                return !request.isContinuous();
            }
            return false;
        }

        if (sourcePos.equals(targetPos) && isTargetMob && request.getPolicy().getDistance() > 0) {
            if (request.isContinuous() && mob instanceof Player attacker && target instanceof Player opponent &&
                    attacker.getCombat().waitForOpponentStep(opponent, request.getPolicy())) {
                if (current != null || journey != null) {
                    cancelCurrent();
                }
                return false;
            }
            // Step away if occupying same tile and interaction policy isn't equal position.
            boolean stepped = navigator.stepRandom(false);
            if (stepped && current != null) {
                cancelCurrent();
            } else if (!stepped && !request.isContinuous()) {
                result = NavigationResult.DIDNT_REACH;
                return true;
            }
            return false;
        }

        if (reached) {
            // When reached: clear walking queue, cancel pathing, and stop action if tracking isn't required.
            reachedOnce = true;
            if (!request.isContinuous()) {
                mob.getWalking().clear();
            }
            if (current != null || journey != null) {
                cancelCurrent();
            }
            return !request.isContinuous();
        }

        if (journey != null) {
            NavigationResult outcome = journey.advance();
            if (outcome == null) {
                return false;
            }
            // The live interaction reach check above is authoritative, even when the planned approach was reached.
            result = outcome == NavigationResult.REACHED ? NavigationResult.DIDNT_REACH : outcome;
            return true;
        }

        if (current != null) {
            if (current.isCompletedExceptionally()) {
                if (request.isContinuous() && targetChanged) {
                    current = null;
                } else {
                    // Could not compute valid path to target.
                    result = NavigationResult.NO_VALID_PATH;
                    return true;
                }
            } else if (current.isDone()) {
                if (!request.isContinuous()) {
                    // Keep the completed path future while its queued steps are being walked. Otherwise, losing
                    // this completion marker makes a one-shot request re-path forever when it stops short.
                    if (mob.getWalking().isEmpty()) {
                        result = NavigationResult.DIDNT_REACH;
                        return true;
                    }
                    return false;
                }

                // Continuous request, prepare for re-pathing.
                current = null;
            }
        }

        // Keep an unchanged search or queued path while waiting for progress.
        if (!targetChanged && (current != null || !mob.getWalking().isEmpty())) {
            return false;
        }

        // Cancel any active asynchronous path before re-pathing a continuous request.
        if (current != null && !current.isDone() && request.isContinuous()) {
            cancelCurrent();
        }

        // Re-path to target if needed.
        if (current == null) {
            boolean objectApproach = target instanceof GameObject &&
                    request.getPolicy().getType() == InteractionType.SIZE && request.getPolicy().getDistance() == 1;
            boolean mobApproach = isTargetMob && request.getOffsetDir().isEmpty() &&
                    request.getPolicy().getDistance() > 0 &&
                    (request.getPolicy().getType() == InteractionType.SIZE ||
                            request.getPolicy().getType() == InteractionType.LINE_OF_SIGHT);
            if (!request.isContinuous() && !isTargetMob && sourcePos.getZ() == targetPos.getZ() &&
                    navigator.getCurrentPending() == request.getPending() &&
                    sourcePos.computeLongestDistance(targetPos) > RoutePathfinder.MAX_RANGE &&
                    request.getPathfinder() instanceof RoutePathfinder route &&
                    !route.supports(sourcePos, targetPos)) {
                List<Position> destinations = objectApproach ?
                        navigator.interactionApproachPositions((Entity) target, request.getOffsetDir()) : List.of(targetPos);
                journey = new BoundedJourney(mob, route, destinations);
            } else if (mobApproach && mob instanceof Player && target instanceof Mob targetMob) {
                current = navigator.walkToMobInteraction(targetMob, request.getPolicy(), request.getPathfinder(), request.isAsync());
            } else if (objectApproach || mobApproach) {
                current = navigator.walkToInteraction((Entity) target, request.getOffsetDir(), request.getPathfinder(), request.isAsync());
            } else {
                current = isTargetMob ?
                    navigator.walk(navigator.computeOffsetPosition((Entity) request.getTarget(), request.getOffsetDir()), request.getPathfinder(), request.isAsync()) :
                    navigator.walk(request.getTarget(), request.getPathfinder(), request.isAsync());
            }
            lastPosition = targetPos;
        }
        return false;
    }

    /**
     * Cancels the active pathfinding future and discards its path. Cancelling the future alone does not stop a path
     * that is already being computed from being applied, so the navigator is told to discard it as well.
     */
    private void cancelCurrent() {
        if (current != null) {
            current.cancel(true);
            current = null;
        }
        if (journey != null) {
            journey.cancel();
            journey = null;
        }
        navigator.discardPaths();
    }

    @Override
    public void onFinished() {
        if (current != null) {
            current.cancel(false);
            current = null;
        }
        if (journey != null) {
            journey.cancel();
            journey = null;
        }
        mob.interact(null);
        if (reachedOnce) {
            result = NavigationResult.REACHED;
        } else if (result == null) {
            result = NavigationResult.DIDNT_REACH;
        }
        navigator.finish(request);
        request.getPending().complete(result);
    }
}
