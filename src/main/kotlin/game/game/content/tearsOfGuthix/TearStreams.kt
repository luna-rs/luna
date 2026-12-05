package game.content.tearsOfGuthix

import api.predef.*
import api.predef.ext.*
import io.luna.game.model.Position
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType

/**
 * The nine weeping walls of Juna's cave and the tears that run down them. Three walls weep blue tears and three weep
 * green at any time; a stream that stops starts again on one of the three dry walls.
 *
 * @author TheLining
 */
object TearStreams {

    /**
     * What runs down a wall.
     */
    enum class Stream { BLUE, GREEN, NONE }

    /**
     * How long a stream runs before it moves, in ticks, on average. Each stream rolls a 1 in [AVERAGE_TICKS] chance
     * to move every tick, so one can move the moment it appears.
     */
    const val AVERAGE_TICKS = 16

    /**
     * One weeping wall.
     *
     * @param position The tile the wall is on.
     * @param stand The tile in the cave a player collects from.
     * @param direction The side of its tile the wall is on.
     * @param mirrored Whether the wall shows the mirrored tear objects.
     * @param stream What runs down the wall. Starts as the map has it.
     */
    class Wall(val position: Position, val stand: Position, private val direction: ObjectDirection,
               private val mirrored: Boolean, stream: Stream) {

        var stream = stream
            private set

        /**
         * Changes what runs down this wall, for everyone who can see it.
         */
        fun show(next: Stream) {
            stream = next
            val id = when (next) {
                Stream.BLUE -> if (mirrored) 6665 else 6661
                Stream.GREEN -> if (mirrored) 6666 else 6662
                Stream.NONE -> if (mirrored) 6667 else 6663
            }
            world.addObject(id, position, ObjectType.STRAIGHT_INSIDE_WALL_DECORATION, direction)
        }
    }

    private fun south(x: Int, mirrored: Boolean, stream: Stream) =
        Wall(Position(x, 9514, 2), Position(x, 9515, 2), ObjectDirection.NORTH, mirrored, stream)

    private fun north(x: Int, mirrored: Boolean, stream: Stream) =
        Wall(Position(x, 9520, 2), Position(x, 9519, 2), ObjectDirection.SOUTH, mirrored, stream)

    private fun east(y: Int, mirrored: Boolean, stream: Stream) =
        Wall(Position(3261, y, 2), Position(3260, y, 2), ObjectDirection.WEST, mirrored, stream)

    /**
     * The walls, three to a side.
     */
    val WALLS = listOf(
        south(3257, false, Stream.GREEN), south(3258, true, Stream.GREEN), south(3259, false, Stream.GREEN),
        north(3257, true, Stream.BLUE), north(3258, false, Stream.BLUE), north(3259, true, Stream.BLUE),
        east(9516, false, Stream.NONE), east(9517, true, Stream.NONE), east(9518, false, Stream.NONE))

    /**
     * The wall on [position], if any.
     */
    fun wallAt(position: Position): Wall? = WALLS.firstOrNull { it.position == position }

    /**
     * Gives every running stream its chance to move to a dry wall.
     */
    fun process() {
        for (wall in WALLS.filter { it.stream != Stream.NONE }) {
            if (rand().nextInt(AVERAGE_TICKS) != 0) continue
            val dry = WALLS.filter { it.stream == Stream.NONE }.random()
            dry.show(wall.stream)
            wall.show(Stream.NONE)
        }
    }
}
