package io.luna.game.model.path;

import io.luna.game.model.Position;
import io.luna.game.model.collision.CollisionFlag;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.path.route.RoutePathfinder;
import io.luna.game.model.path.route.RouteStrategy;

/**
 * Creates the pathfinders that suit each kind of mob.
 * <p>
 * Native routes use a bounded {@link RoutePathfinder}. Long journeys use the same route finder for each web-walker leg.
 *
 * @author hydrozoa
 */
public final class Pathfinders {

    /**
     * Creates a pathfinder for a player or bot. Players are never stopped by NPCs or by other players, so the routes
     * lead straight through them.
     *
     * @param mob The player or bot that will walk the routes.
     * @return The new pathfinder.
     */
    public static RoutePathfinder forPlayer(Mob mob) {
        return localForPlayer(mob);
    }

    /**
     * Creates the local player route finder for interactions that are restricted to viewing range.
     */
    public static RoutePathfinder localForPlayer(Mob mob) {
        return new RoutePathfinder(mob.getWorld().getCollisionManager(), mob.size(), 0, RouteStrategy.NORMAL);
    }

    /**
     * Creates a pathfinder for an NPC. NPCs are stopped by other NPCs and by players, so the routes go around them.
     * The NPC moves onto tiles as its {@link Mob#getRouteStrategy() route strategy} allows.
     * <p>
     * Every leg uses the NPC's size, collision flags and movement strategy.
     *
     * @param mob The NPC that will walk the routes.
     * @return The new pathfinder.
     */
    public static RoutePathfinder forNpc(Mob mob) {
        return new RoutePathfinder(mob.getWorld().getCollisionManager(), mob.size(),
                CollisionFlag.BLOCK_NPCS | CollisionFlag.BLOCK_PLAYERS, mob.getRouteStrategy());
    }

    private Pathfinders() {}
}
