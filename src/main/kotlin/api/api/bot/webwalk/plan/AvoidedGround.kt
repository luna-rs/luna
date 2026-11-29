package api.bot.webwalk.plan

import io.luna.game.model.Position
import kotlin.math.abs
import kotlin.math.max

/**
 * Ground that a bot would rather not walk over, such as the reach of monsters that it has learned to fear. The planner
 * walks a bot around it when there is another way, and over it when there is not (see [PlannerCosts.avoidedEntry]).
 *
 * @property spots The patches of ground.
 *
 * @author TheLining
 */
class AvoidedGround(val spots: List<Spot>) {

    /**
     * A patch of ground: every tile of the plane of [centre] that is within [reach] tiles of it.
     */
    data class Spot(val centre: Position, val reach: Int) {

        /**
         * Determines if a tile of a plane is in this patch.
         */
        fun covers(x: Int, y: Int, z: Int): Boolean =
            z == centre.z && max(abs(x - centre.x), abs(y - centre.y)) <= reach
    }

    companion object {

        /**
         * No ground to avoid.
         */
        val NONE = AvoidedGround(emptyList())

        /**
         * How far apart, in tiles, the points of a walk are that are checked. Less than the reach of a spot, so that a
         * walk can't step over one.
         */
        private const val STEP = 2
    }

    /**
     * Whether there is no ground to avoid.
     */
    val isEmpty: Boolean
        get() = spots.isEmpty()

    // The box around every spot, so that most walks are let through without checking them.
    private val minX = spots.minOfOrNull { it.centre.x - it.reach } ?: 0
    private val maxX = spots.maxOfOrNull { it.centre.x + it.reach } ?: -1
    private val minY = spots.minOfOrNull { it.centre.y - it.reach } ?: 0
    private val maxY = spots.maxOfOrNull { it.centre.y + it.reach } ?: -1

    /**
     * Determines if a position is on the ground.
     */
    fun covers(position: Position): Boolean = spots.any { it.covers(position.x, position.y, position.z) }

    /**
     * Determines if a walk between two positions on one plane passes over the ground. Walks between waypoints are short,
     * so the straight line between them stands for the path, checked every [STEP] tiles.
     */
    fun crosses(from: Position, to: Position): Boolean {
        if (spots.isEmpty() || from.z != to.z ||
            max(from.x, to.x) < minX || minOf(from.x, to.x) > maxX ||
            max(from.y, to.y) < minY || minOf(from.y, to.y) > maxY) {
            return false
        }
        val points = max(1, from.computeLongestDistance(to) / STEP)
        for (point in 0..points) {
            val x = from.x + (to.x - from.x) * point / points
            val y = from.y + (to.y - from.y) * point / points
            if (spots.any { it.covers(x, y, from.z) }) {
                return true
            }
        }
        return false
    }
}
