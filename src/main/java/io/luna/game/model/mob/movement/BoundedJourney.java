package io.luna.game.model.mob.movement;

import api.bot.webwalk.model.EdgeType;
import api.bot.webwalk.plan.PlanLeg;
import api.bot.webwalk.plan.WebWalkPlan;
import api.bot.webwalk.walk.WebWalker;
import io.luna.game.model.Position;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.path.route.RoutePathfinder;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Executes one native navigation request through a bounded web-walker plan. Only the current leg is searched
 * and queued by the local route finder. Planning and local searches never block the game thread.
 *
 * @author lare96
 */
final class BoundedJourney {

    private static final long PLAN_TIMEOUT_TICKS = 50;

    private final Mob mob;
    private final WalkingNavigator navigator;
    private final RoutePathfinder finder;
    private final List<Position> destinations;
    private CompletableFuture<WebWalkPlan> planning;
    private CompletableFuture<Void> walking;
    private Position start;
    private long planDeadline;
    private Position legTarget;
    private List<PlanLeg> legs = List.of();
    private int nextLeg;
    private boolean replanned;

    BoundedJourney(Mob mob, RoutePathfinder finder, List<Position> destinations) {
        this.mob = mob;
        this.navigator = mob.getNavigator();
        this.finder = finder;
        this.destinations = List.copyOf(destinations);
        plan();
    }

    private void plan() {
        mob.getWalking().clear();
        start = mob.getPosition();
        planDeadline = mob.getWorld().getCurrentTick() + PLAN_TIMEOUT_TICKS;
        nextLeg = 0;
        legs = List.of();
        planning = WebWalker.planBoundedJourneyAsync(mob, start, destinations, finder);
    }

    /**
     * Advances the current journey on the game thread. A null result means that it is still in progress.
     */
    NavigationResult advance() {
        if (planning != null) {
            if (!planning.isDone()) {
                return mob.getWorld().getCurrentTick() >= planDeadline ? retry() : null;
            }
            if (planning.isCompletedExceptionally()) {
                return NavigationResult.NO_VALID_PATH;
            }
            WebWalkPlan plan = planning.getNow(null);
            planning = null;
            if (plan == null) {
                return NavigationResult.NO_VALID_PATH;
            }
            if (!mob.getPosition().equals(start)) {
                return retry();
            }
            legs = plan.getLegs();
        }

        if (walking != null) {
            if (!walking.isDone()) {
                return null;
            }
            if (walking.isCompletedExceptionally()) {
                return retry();
            }
            if (!mob.getPosition().equals(legTarget)) {
                if (!mob.getWalking().isEmpty()) {
                    return null;
                }
                return retry();
            }
            walking = null;
        }

        while (nextLeg < legs.size()) {
            PlanLeg leg = legs.get(nextLeg++);
            Position origin = mob.getPosition();
            legTarget = leg.getTo();
            if (origin.equals(legTarget)) {
                continue;
            }
            if (leg.getType() != EdgeType.WALK || !origin.equals(leg.getFrom()) ||
                    origin.getZ() != legTarget.getZ() || !finder.supports(origin, legTarget) ||
                    !finder.allows(legTarget)) {
                return retry();
            }
            walking = navigator.walkBounded(legTarget, finder);
            return null;
        }
        return destinations.contains(mob.getPosition()) ? NavigationResult.REACHED : NavigationResult.DIDNT_REACH;
    }

    /**
     * Replans once from the actual location if collision or movement changed during the journey.
     */
    private NavigationResult retry() {
        cancel();
        navigator.discardPaths();
        if (replanned) {
            return NavigationResult.DIDNT_REACH;
        }
        replanned = true;
        plan();
        return null;
    }

    /**
     * Cancels only this journey's outstanding work.
     */
    void cancel() {
        if (planning != null) {
            planning.cancel(false);
            planning = null;
        }
        if (walking != null) {
            walking.cancel(false);
            walking = null;
        }
    }
}
