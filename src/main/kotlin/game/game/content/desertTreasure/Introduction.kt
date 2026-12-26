package game.content.desertTreasure

import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.questRewards.QuestRewards
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import game.content.desertTreasure.DesertTreasure as Quest
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.varp.PersistentVarp.DESERT_TREASURE_MATERIALS

/**
 * Eblis accepts partial deliveries, including certificates, without charging for excess items.
 *
 * @author lare96
 */
class Material(val name: String, val count: Int, val shift: Int, val width: Int) {
    private val mask = (1 shl width) - 1

    fun paid(p: Player) = (p.varpManager.getValue(DESERT_TREASURE_MATERIALS) ushr shift) and mask

    fun deliver(p: Player, id: Int) {
        if (Quest.stage(p) != 7) return
        val before = paid(p)
        val quantity = minOf(count - before, p.inventory.computeAmountForId(id))
        if (quantity <= 0 || !p.inventory.remove(Item(id, quantity))) return
        val flags = p.varpManager.getValue(DESERT_TREASURE_MATERIALS)
        p.varpManager.setAndSendValue(DESERT_TREASURE_MATERIALS, flags + (quantity shl shift))
        p.sendMessage("Eblis accepts $quantity. ${count - before - quantity} more needed.")
        if (Introduction.materials.values.all { it.paid(p) == it.count }) Quest.advance(p, 7, 8)
    }
}

/**
 * The Bedabin expedition, the Dig Site translation and the six mirrors.
 *
 * @author lare96
 */
object Introduction {
    const val ACCEPT = "I'll take the etchings."
    const val SHARE = "We'll split the treasure."
    const val BREW = "A Bandit's brew and a rumour, please."
    const val HELP = "I'll gather the materials."
    const val RING = "I'll recover your cross."
    const val DEAL = "I'll hunt Dessous."
    const val FREE = "I'll free them."
    val materials = linkedMapOf(
        1513 to Material("Magic logs", 12, 6, 12),
        2353 to Material("Steel bars", 6, 18, 6),
        1775 to Material("Molten glass", 6, 24, 6),
        526 to Material("Bones", 1, 30, 1),
        592 to Material("Ashes", 1, 31, 1),
        973 to Material("Charcoal", 1, 0, 1),
        565 to Material("Blood rune", 1, 1, 1)
    )

    fun offer(p: Player, npc: Npc, text: String, option: String, accept: (Player) -> Unit) {
        val portrait = when (npc.id) {
            1922 -> 1923
            1932 -> 1933
            else -> npc.id
        }
        p.newDialogue().npc(portrait, text).options(option, {
            if (it.isAlive && npc.isAlive && it.position.isWithinDistance(npc.position, 4)) accept(it)
        }, "Not now.", {}).open()
    }

    fun archaeologist(p: Player, npc: Npc) {
        when (Quest.stage(p)) {
            0 -> if (Quest.qualifies(p)) {
                offer(p, npc, "These marks mention a buried city. Can you find a translator at the Dig Site?", ACCEPT) {
                    if (Quest.stage(it) == 0 && Quest.qualifies(it) && QuestRewards.give(it, 4654)) Quest.advance(it, 0, 1)
                }
            } else p.sendMessage("Read the requirements in your Desert Treasure journal first.")
            1 -> if (!QuestRewards.owns(p, 4654)) QuestRewards.give(p, 4654)
                else p.sendMessage("The expert is in the Dig Site examination centre.")
            2 -> p.sendMessage("The expert should have finished by now.")
            3 -> if (p.inventory.remove(4655)) Quest.advance(p, 3, 4)
                else p.sendMessage("Bring me the translation from the Dig Site.")
            4 -> offer(p, npc, "Four diamonds! Will you search the Bandit Camp while I study the pyramid?", SHARE) {
                Quest.advance(it, 4, 5)
            }
            else -> p.sendMessage("The bandits guard their history. Try the bartender.")
        }
    }

    fun expert(p: Player) {
        when (Quest.stage(p)) {
            1 -> if (p.inventory.remove(4654)) {
                Quest.advance(p, 1, 2)
                p.sendMessage("The expert takes the etchings and asks for time to translate them.")
            } else p.sendMessage("I'll need the original etchings.")
            2, 3 -> if (!QuestRewards.owns(p, 4655) && QuestRewards.give(p, 4655)) {
                Quest.advance(p, 2, 3)
                p.sendMessage("The expert hands you a translation of the ancient tablet.")
            } else p.sendMessage("Take the translation back to the archaeologist.")
            else -> p.newDialogue().npc(619, "I study the ancient inscriptions found here.").open()
        }
    }

    fun bartender(p: Player, npc: Npc): Boolean {
        if (Quest.stage(p) != 5) return false
        offer(p, npc, "For 650 coins I'll pour you our special brew. What have you heard?", BREW) {
            if (Quest.stage(it) != 5) return@offer
            if (!QuestRewards.canPay(it, 650)) it.sendMessage("The bartender wants 650 coins.")
            else if (QuestRewards.give(it, 4627, 650)) {
                Quest.advance(it, 5, 6)
                it.sendMessage("The bartender lowers his voice. 'Ask Eblis about the four diamonds.'")
            }
        }
        return true
    }

    fun village(p: Player, npc: Npc) {
        when (Quest.stage(p)) {
            6 -> offer(p, npc, "Six mirrors could trace the diamonds. Will you bring me the components?", HELP) {
                Quest.advance(it, 6, 7)
                it.sendMessage("Use the supplies listed in your journal on Eblis. He accepts notes.")
            }
            7 -> p.sendMessage("Use the remaining supplies on me. Check your journal for quantities.")
            8, 9 -> {
                p.mirrors = 1
                Quest.advance(p, Quest.stage(p), 10)
                p.sendMessage("Meet me by the hill east of the camp.")
            }
            else -> p.sendMessage("You should speak to the bartender about the camp's history.")
        }
    }

    fun mirrors(p: Player) {
        when (Quest.stage(p)) {
            10 -> {
                p.newDialogue().npc(1925, "Look into my mirrors. Four show guardians, one shows a prison and one reflects only the present.")
                    .npc(1925, "Fit the diamonds to the obelisks around the pyramid to break the seal.")
                    .then { Quest.advance(it, 10, Quest.HUNT) }.open()
            }
            Quest.HUNT -> {
                val lost = Diamond.values().firstOrNull { p.defeated and it.bit != 0 && !it.placed(p) && !QuestRewards.owns(p, it.item) }
                if (lost != null) lost.award(p)
                else p.sendMessage("The mirrors show where to seek the four diamonds.")
            }
            Quest.PYRAMID -> p.sendMessage("Climb the pyramid and free Azzanadra.")
            else -> p.sendMessage("I have work to do.")
        }
    }

    fun rasolo(p: Player, npc: Npc): Boolean {
        if (!Quest.hunting(p) || Diamond.SHADOW.placed(p)) return false
        when (p.shadow) {
            0 -> offer(p, npc, "A bandit stole my gilded cross. I'll trade a ring for it.", RING) {
                if (Quest.hunting(it) && it.shadow == 0) it.shadow = 1
            }
            1, 2 -> if (p.inventory.replace(4674, 4657)) p.shadow = 3
                else p.sendMessage("Bring me the cross from the locked chest in the Bandit Camp.")
            else -> if (!QuestRewards.owns(p, 4657)) QuestRewards.give(p, 4657)
                else p.sendMessage("Wear my ring near the picnic tables to see the ladder.")
        }
        return true
    }
}
