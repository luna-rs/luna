package game.obj.entrances

import api.predef.*
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.mob.Player

/**
 * The way in and out of Scurrius' lair at the east end of the Varrock Sewers. The broken bars lead in, and the sewage
 * water leads out.
 *
 * The map importer in `data/tools/maps` gives the objects numbers that change with its list of areas, so they are
 * found by name and option. A cache without the lair has neither of them.
 *
 * @author cbartram
 */
object ScurriusLair {

    /**
     * The room of the boss.
     */
    val AREA: Area = Area.of(3290, 9858, 3307, 9877, 0)

    /**
     * Where players stand after climbing in through the bars.
     */
    val INSIDE = Position(3290, 9868)

    /**
     * Where players stand in the sewers after leaving through the water.
     */
    val OUTSIDE = Position(3281, 9868)

    /**
     * Crawling through a gap.
     */
    private const val CRAWL = 844

    /**
     * Returns the numbers of the bars into the lair.
     */
    fun bars(): List<Int> = find("Broken bars", 0, "Climb-through (normal)")

    /**
     * Returns the numbers of the water out of the lair.
     */
    fun water(): List<Int> = find("Sewage water", 1, "Quick-escape")

    private fun find(name: String, option: Int, text: String) = GameObjectDefinition.ALL.filterNotNull()
        .filter { it.name == name && it.hasAction(option, text) }.map { it.id() }

    /**
     * Moves [plr] from the sewers into the lair.
     */
    fun enter(plr: Player) = Entrances.travel(plr, INSIDE, "You climb through the broken bars.", delay = 1,
                                              animation = CRAWL)

    /**
     * Moves [plr] from the lair back into the sewers.
     */
    fun leave(plr: Player) = Entrances.travel(plr, OUTSIDE, "You wade through the sewage water.", delay = 1)

    /**
     * Tells [plr] how many players are in the lair.
     */
    fun peek(plr: Player) = plr.sendMessage(peekMessage(world.players.count { AREA.contains(it.position) }))

    /**
     * Returns what a player sees who peeks into a lair with [players] in it.
     */
    fun peekMessage(players: Int) = when (players) {
        0 -> "You peek through the bars. Nobody is inside."
        1 -> "You peek through the bars and see 1 adventurer inside."
        else -> "You peek through the bars and see $players adventurers inside."
    }
}
