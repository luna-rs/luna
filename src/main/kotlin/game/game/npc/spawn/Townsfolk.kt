package game.npc.spawn

import api.predef.*
import io.luna.util.parser.impl.ImportedNpcs

/**
 * The people of the imported map areas who only have a word or two for a player.
 *
 * TODO Their Old School quests, such as Song of the Elves, Sins of the Father and Beneath Cursed Sands, do not exist here.
 *
 * @author cbartram
 */
object Townsfolk {

    /**
     * Gives everybody in [lines], by their Old School number, a line of their own.
     */
    fun talk(lines: Map<Int, String>) = lines.forEach { (npc, line) -> talk(listOf(npc), line) }

    /**
     * Lets each of [npcs], given by their Old School numbers, say one of [lines] at random.
     */
    fun talk(npcs: Iterable<Int>, vararg lines: String) {
        for (npc in npcs) npc1(ImportedNpcs.npc(npc)) { plr.newDialogue().npc(targetNpc.id, lines.random()).open() }
    }
}
