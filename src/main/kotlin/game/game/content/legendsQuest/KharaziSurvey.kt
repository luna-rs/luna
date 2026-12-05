// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.predef.crafting
import api.predef.rand
import game.content.legendsQuest.LegendsQuest as Quest
import game.skill.Skills
import io.luna.game.model.area.Area
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation

/**
 * The three map sections and the Foresters' exchange of a bull roarer for a copy.
 *
 * @author lare96
 */
object KharaziSurvey {
    const val PAPYRUS = 970
    const val CHARCOAL = 973
    const val COPY_MAP = "Yes, go ahead make a copy!"
    val foresters = intArrayOf(401, 402)
    private val sections = listOf(
        Area.of(2757, 2882, 2815, 2935, 0),
        Area.of(2816, 2882, 2879, 2935, 0),
        Area.of(2880, 2882, 2974, 2935, 0))
    private val directions = listOf("Western", "Middle", "Eastern")
    private const val MAP_BITS = 0b111

    fun inJungle(player: Player) = sections.any { player.position in it }

    fun sectionMapped(player: Player, section: Int) = Quest.flags(player) and (1 shl section) != 0

    fun read(player: Player, finished: Boolean) {
        val dialogue = player.newDialogue()
        if (finished) dialogue.text("The map of the Kharazi Jungle is complete.")
        dialogue.options("Read Mission Briefing.", {
            it.newDialogue().text("Map the west, middle and east of the Kharazi Jungle.",
                "Make contact with its people and bring the Legends' Guild a gift.").open()
        }, if (finished) "Close." else "Start Mapping Kharazi Jungle.", {
            if (!finished) map(it)
        }).open()
    }

    fun map(player: Player) {
        if (!player.isAlive || Quest.stage(player) in Quest.RETURNED_TO_RADIMUS until Quest.COMPLETE ||
            !Quest.has(player, Quest.NOTES)) return
        val section = sections.indexOfFirst { player.position in it }
        when {
            section < 0 -> player.sendMessage("You need to be in the Kharazi Jungle to map it.")
            sectionMapped(player, section) -> player.sendMessage("You have already mapped this part of the jungle.")
            !Quest.has(player, PAPYRUS) || !Quest.has(player, CHARCOAL) ->
                player.sendMessage("You need papyrus and charcoal to complete this map.")
            player.crafting.level < 50 -> player.sendMessage("You need level 50 Crafting to map the jungle.")
            !Skills.success(100, 250, player.crafting.level) -> {
                when (rand().nextInt(128)) {
                    in 0..39 -> player.sendMessage("You make a mess but manage to save the paper.")
                    in 40..64 -> {
                        player.inventory.remove(Item(CHARCOAL))
                        player.sendMessage("You snap your stick of charcoal.")
                    }
                    in 65..89 -> {
                        player.inventory.remove(Item(PAPYRUS))
                        player.sendMessage("You spoil the papyrus while drawing the map.")
                    }
                    else -> {
                        player.inventory.removeAll(listOf(Item(PAPYRUS), Item(CHARCOAL)))
                        player.sendMessage("You fall and ruin both the paper and the charcoal.")
                    }
                }
            }
            else -> {
                player.animation(Animation(909))
                player.inventory.remove(Item(PAPYRUS))
                val updated = Quest.flags(player) or (1 shl section)
                if (updated and MAP_BITS != MAP_BITS) {
                    Quest.flags(player, updated)
                    player.sendMessage("You map the ${directions[section].lowercase()} part of the Kharazi Jungle.")
                } else {
                    player.inventory.updateAll(listOf(Item(Quest.COMPLETED_MAP)), listOf(Item(Quest.NOTES)))
                    Quest.flags(player, updated and MAP_BITS.inv())
                    Quest.advance(player, Quest.STARTED, Quest.MAPPED_JUNGLE)
                    player.sendMessage("You have finished mapping the Kharazi Jungle.")
                }
            }
        }
    }

    fun replaceNotes(player: Player): Boolean {
        if (Quest.stage(player) !in Quest.STARTED until Quest.RETURNED_TO_RADIMUS ||
            Quest.owns(player, Quest.NOTES) || Quest.owns(player, Quest.COMPLETED_MAP) ||
            player.inventory.computeAmountForId(995) < 30) return false
        if (!player.inventory.updateAll(listOf(Item(Quest.NOTES)), listOf(Item(995, 30)))) {
            player.sendMessage("Make room for the new notes first.")
            return false
        }
        Quest.flags(player, Quest.flags(player) and MAP_BITS.inv())
        return true
    }

    fun forester(player: Player, id: Int) {
        player.newDialogue().npc(id, "Hello friend. You're a long way from civilisation!")
            .options("How do I get into the Kharazi Jungle?", {
                it.newDialogue().npc(id, "You'll need an axe and a machete to cut through the undergrowth.").open()
            }, "Have you seen any natives in the jungle?", {
                it.newDialogue().npc(id, "Sometimes I hear them in the trees. If you have something",
                    "interesting, perhaps we could trade.").open()
            }, "Goodbye.", {}).open()
    }

    fun showMap(player: Player, id: Int) {
        if (!Quest.has(player, Quest.COMPLETED_MAP)) return
        if (Quest.owns(player, Quest.BULLROARER)) {
            player.newDialogue().npc(id, "It's a great map. Thanks for letting me take a copy!").open()
            return
        }
        player.newDialogue().npc(id, "What an impressive map! Could I make a copy?",
            "I have something that may help you meet the natives.")
            .options(COPY_MAP, {
                if (Quest.has(it, Quest.COMPLETED_MAP) && !Quest.owns(it, Quest.BULLROARER) &&
                    Quest.give(it, Quest.BULLROARER)) {
                    Quest.advance(it, Quest.MAPPED_JUNGLE, Quest.RECEIVED_BULLROARER)
                    it.newDialogue().npc(id, "Swing that above your head in the jungle.",
                        "The sound may attract a native.").open()
                }
            }, "Sorry, I must complete my quest.", {}).open()
    }
}
