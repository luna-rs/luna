package game.content.fightArena

import api.predef.ext.*
import game.content.fightArena.FightArena as Quest

import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject

/**
 * Khazard supplies are available independently of the rescue. Only the story records their use.
 *
 * @author lare96
 */
object ArenaSupplies {
    const val BUY = "I'd like a Khali brew please."
    const val BEER = "I'll have a beer please."
    const val DRINK = "Would you like a drink?"
    val chest = Position(2613, 3189)
    val cell = Position(2617, 3167)

    private fun disguised(player: Player) = player.equipment.contains(Quest.HELMET) &&
        player.equipment.contains(Quest.ARMOUR)

    internal fun search(player: Player) {
        val missing = listOf(Quest.HELMET, Quest.ARMOUR).filterNot {
            player.inventory.contains(it) || player.equipment.contains(it)
        }
        if (player.inventory.computeRemainingSize() < missing.size) {
            player.sendMessage("Make room for the guard's equipment first.")
            return
        }
        missing.forEach { player.inventory.add(it) }
        player.sendMessage(when (missing.singleOrNull()) {
            Quest.HELMET -> "You find a Khazard helmet."
            Quest.ARMOUR -> "You find a suit of Khazard armour."
            else -> if (missing.isEmpty()) "You already have the guard's uniform." else "You find a Khazard helmet and armour."
        })
        Quest.advance(player, Quest.STARTED, Quest.ARMOURED)
    }

    internal fun barman(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, "What can I get you?")
            .options(BEER, { buy(it, npc, 1917, 2) }, BUY, { buy(it, npc, Quest.BREW, 5) }, "Got any news?", {
                it.newDialogue().npc(npc.id, "Khazard makes his prisoners fight for the crowd. Poor souls.").open()
            }).open()
    }

    private fun buy(player: Player, npc: Npc, id: Int, price: Int) {
        if (!ArenaDialogue.near(player, npc)) return
        val coins = Item(995, price)
        when {
            !player.inventory.contains(coins) -> player.sendMessage("You'll need $price coins.")
            player.inventory.isFull && player.inventory.computeAmountForId(995) > price ->
                player.sendMessage("Make room for your drink.")
            player.inventory.remove(coins) -> {
                player.inventory.add(id)
                player.sendMessage("You pay the barman $price coins.")
            }
        }
    }

    internal fun guard(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        when {
            npc.z != 0 || !disguised(player) -> dialogue.npc(npc.id, "This area is restricted. Out!")
            stage == Quest.ARMOURED -> dialogue.npc(npc.id, "You're new here, aren't you? It's such a dull job.")
                .npc(npc.id, "I could do with a drink. Too much Khali brew and I'll fall asleep.")
                .then {
                    if (ArenaDialogue.near(it, npc) && disguised(it)) Quest.advance(it, stage, Quest.THIRSTY)
                }
            player.inventory.contains(Quest.KEYS) && stage != Quest.THIRSTY -> dialogue.npc(npc.id, "You've got the keys. Keep an eye on the prisoners.")
            stage == Quest.KEYS_GIVEN && !player.bank.contains(Quest.KEYS) -> dialogue.npc(npc.id, "Lost the keys? Take my spare set.").then {
                if (ArenaDialogue.near(it, npc) && Quest.stage(it) == stage && disguised(it) &&
                    !it.inventory.contains(Quest.KEYS)) it.inventory.add(Quest.KEYS)
            }
            player.inventory.contains(Quest.BREW) -> dialogue.npc(npc.id, "Have you got a drink for me?")
                .options(DRINK, {
                    it.newDialogue().npc(npc.id, "Just one, then... Ooh, the room's spinning!")
                        .npc(npc.id, "Take the keys and mind the prisoners for me.")
                        .then { guard -> exchange(guard, npc) }.open()
                }, "Maybe later.", { })
            else -> dialogue.npc(npc.id, "I'd give you my keys for a Khali brew from the pub.")
        }
        dialogue.open()
    }

    private fun exchange(player: Player, npc: Npc) {
        if (!ArenaDialogue.near(player, npc) || !disguised(player) ||
            !player.inventory.remove(Quest.BREW)) return
        if (!player.inventory.contains(Quest.KEYS)) player.inventory.add(Quest.KEYS)
        Quest.advance(player, Quest.THIRSTY, Quest.KEYS_GIVEN)
    }

    internal fun unlock(player: Player, gate: GameObject, slot: Int) {
        if (gate.position != cell || !player.inventory.contains(slot, Quest.KEYS)) return
        if (Quest.stage(player) != Quest.KEYS_GIVEN) {
            player.sendMessage("The keys fit the cell gate.")
            return
        }
        player.newDialogue().npc(Quest.JEREMY, "Quick! They've taken my dad to fight!")
            .then {
                if (it.position.isWithinDistance(cell, 2) && it.inventory.contains(Quest.KEYS) &&
                    Quest.advance(it, Quest.KEYS_GIVEN, Quest.RESCUED)) {
                    ArenaDialogue.enter(it)
                }
            }.open()
    }
}
