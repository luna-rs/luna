package api.bot.webwalk.plan

import io.luna.game.model.Position
import io.luna.game.model.collision.CollisionManager
import io.luna.game.model.path.FallbackPathfinder
import io.luna.game.model.path.GamePathfinder
import io.luna.game.model.path.PathResultType
import io.luna.game.model.path.astar.LongRangePathfinder
import io.luna.game.model.path.route.RouteFinder
import io.luna.game.model.path.route.RoutePathfinder
import io.luna.game.model.path.route.RouteStrategy

/**
 * Tells how long it takes to walk between two positions.
 *
 * The planner asks this to link the start and the destination of a trip to the nodes of the graph. It is not asked about
 * anything that is already linked in the graph.
 *
 * @author Hydrozoa
 */
fun interface WalkEstimator {

    /**
     * Finds the time that it takes to walk between two positions.
     *
     * @param from Where the walk starts.
     * @param to Where the walk ends.
     * @return The time, in game ticks while running, or `null` if the positions can't be walked between.
     */
    fun ticks(from: Position, to: Position): Int?

    /**
     * Finds a walk within the given number of running ticks.
     */
    fun ticksWithin(from: Position, to: Position, maxTicks: Int): Int? =
        ticks(from, to)?.takeIf { it <= maxTicks }
}

/**
 * A [WalkEstimator] that finds the time that it takes to run in a straight line, and that all positions on the same plane
 * can be walked between. It knows nothing of walls, so it is only for tests and for planning without a world.
 *
 * @author Hydrozoa
 */
object StraightLineWalkEstimator : WalkEstimator {

    override fun ticks(from: Position, to: Position): Int? {
        if (from.z != to.z) {
            return null
        }
        return ticksForTiles(from.computeLongestDistance(to))
    }
}

/**
 * Computes the ticks that it takes to run a number of tiles, which is two tiles in a tick.
 */
fun ticksForTiles(tiles: Int): Int = (tiles + 1) / 2

/**
 * A [WalkEstimator] that finds the route with the pathfinders that bots use, and counts its tiles.
 *
 * It reads the snapshots of the collision, so it is safe to use from any thread.
 *
 * @param collision The collision of the world.
 * @param longRange If routes beyond the range of the route finder go to a long range pathfinder. If not, they can't be
 * walked.
 * @param doors The doors of the web. A route that goes through one of them can't be walked, because the door may be shut by
 * the time the bot gets there. It has to be crossed with the door, which is opened if it is closed.
 *
 * @author Hydrozoa
 */
class PathfinderWalkEstimator(private val collision: CollisionManager,
                              longRange: Boolean = true,
                              private val doors: DoorCrossings? = null) : WalkEstimator {

    /**
     * The pathfinder that finds the routes.
     */
    private val pathfinder: GamePathfinder<Position> = RoutePathfinder(collision, 1, 0, RouteStrategy.NORMAL).let { route ->
        if (longRange) {
            FallbackPathfinder<Position>(route) { origin -> LongRangePathfinder(collision, origin.z) }
        } else {
            route
        }
    }

    override fun ticks(from: Position, to: Position): Int? {
        val result = pathfinder.find(from, to)
        if (result.type != PathResultType.COMPLETE && result.type != PathResultType.EMPTY) {
            return null
        }
        return pathTicks(from, result.path)
    }

    override fun ticksWithin(from: Position, to: Position, maxTicks: Int): Int? {
        if (from.z != to.z || ticksForTiles(from.computeLongestDistance(to)) > maxTicks) {
            return null
        }
        if (maxTicks >= RouteFinder.SEARCH_SIZE / 2) {
            return super.ticksWithin(from, to, maxTicks)
        }
        // A route of at most maxSteps must fit inside this square around the endpoints' midpoint.
        val maxSteps = 2 * maxTicks
        val baseX = Math.floorDiv(from.x + to.x - maxSteps, 2)
        val baseY = Math.floorDiv(from.y + to.y - maxSteps, 2)
        val route = boundedRoutes.get().findInScene(collision.view(true), from, to, baseX, baseY, maxSteps + 1, 1,
                                                    RouteStrategy.NORMAL)
        return if (route.isSuccess) pathTicks(from, route.waypoints)?.takeIf { it <= maxTicks } else null
    }

    private fun pathTicks(from: Position, path: Iterable<Position>): Int? {
        if (doors != null && doors.crosses(from, path)) {
            return null
        }
        var tiles = 0
        var previous = from
        for (waypoint in path) {
            tiles += previous.computeLongestDistance(waypoint)
            previous = waypoint
        }
        return ticksForTiles(tiles)
    }

    private companion object {
        val boundedRoutes = ThreadLocal.withInitial(::RouteFinder)
    }
}
