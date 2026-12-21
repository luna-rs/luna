package api.bot.webwalk.plan

import io.luna.game.model.Position
import io.luna.util.HashUtils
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
data class AvoidedGround(val spots: List<Spot>) {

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

        /**
         * The width, in tiles, of the squares that the spots are filed under.
         */
        private const val CELL_BITS = 4

        /**
         * The key of the square that a tile is in.
         */
        private fun cell(x: Int, y: Int, z: Int): Long =
            (z.toLong() shl 40) or ((x shr CELL_BITS).toLong() shl 20) or (y shr CELL_BITS).toLong()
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

    // The spots that reach into each square, so that a tile is only checked against the spots near it. Ground made from
    // the monsters of the whole world can have thousands of spots.
    private val cellKeys: LongArray
    private val cellSpots: Array<List<Spot>?>

    init {
        val cells = HashMap<Long, MutableList<Spot>>()
        for (spot in spots) {
            val centre = spot.centre
            for (cx in ((centre.x - spot.reach) shr CELL_BITS)..((centre.x + spot.reach) shr CELL_BITS)) {
                for (cy in ((centre.y - spot.reach) shr CELL_BITS)..((centre.y + spot.reach) shr CELL_BITS)) {
                    cells.getOrPut(cell(cx shl CELL_BITS, cy shl CELL_BITS, centre.z)) { ArrayList(2) } += spot
                }
            }
        }
        // A read-only primitive-key table avoids boxing every cell checked along a route.
        val capacity = Integer.highestOneBit(max(1, cells.size * 2 - 1)) shl 1
        cellKeys = LongArray(capacity)
        cellSpots = arrayOfNulls(capacity)
        for ((key, entries) in cells) {
            val slot = cellSlot(key)
            cellKeys[slot] = key
            cellSpots[slot] = entries
        }
    }

    private fun cellSlot(key: Long): Int {
        val mask = cellKeys.size - 1
        var slot = HashUtils.mix32(java.lang.Long.hashCode(key)) and mask
        while (cellSpots[slot] != null && cellKeys[slot] != key) {
            slot = (slot + 1) and mask
        }
        return slot
    }

    /**
     * Determines if a tile of a plane is on the ground.
     */
    private fun covers(x: Int, y: Int, z: Int): Boolean {
        val entries = cellSpots[cellSlot(cell(x, y, z))] ?: return false
        for (index in entries.indices) {
            if (entries[index].covers(x, y, z)) return true
        }
        return false
    }

    /**
     * Determines if a position is on the ground.
     */
    fun covers(position: Position): Boolean = covers(position.x, position.y, position.z)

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
            if (covers(x, y, from.z)) {
                return true
            }
        }
        return false
    }

    /**
     * Joins this ground with [other].
     */
    operator fun plus(other: AvoidedGround): AvoidedGround = when {
        other.isEmpty -> this
        isEmpty -> other
        else -> AvoidedGround(spots + other.spots)
    }
}
