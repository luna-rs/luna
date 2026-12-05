package game.content.undergroundPass

import api.predef.ext.*
import game.combat.spells.IbanStaff
import io.luna.game.model.EntityState
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * The Dark Mage and Klank's services, adapted from Lost City's revision-377 scripts.
 *
 * @author lare96
 */
object PassServices {
    const val DARK_MAGE = 1001
    const val DISCIPLE = 1002
    const val KLANK = 995
    const val GAUNTLETS = 1495

    private const val BROKEN_STAFF = 1410
    private const val REPAIR_PRICE = 200_000
    private const val GAUNTLETS_PRICE = 5_000

    /**
     * The disciple leaves a broken staff for a killer who owns neither form.
     */
    fun dropBrokenStaff(player: Player, disciple: Npc) {
        if (player.isEventBot || listOf(player.inventory, player.equipment, player.bank).any {
                it.contains(IbanStaff.STAFF) || it.contains(BROKEN_STAFF)
            }) return
        val view = ChunkUpdatableView.localView(player)
        player.world.addItem(DeathGroundItem(player.context, BROKEN_STAFF, 1, disciple.position, view, disciple))
    }

    fun talkToDarkMage(player: Player, mage: Npc) {
        val dialogue = player.newDialogue()
            .npc(DARK_MAGE, "I experiment with dark magic. It's a dangerous craft.")
        if (player.inventory.contains(BROKEN_STAFF)) {
            dialogue.player("Could you fix this staff?")
                .npc(DARK_MAGE, "Iban's staff! I can repair it for 200,000 coins.")
                .options("Okay then.", { repairStaff(it, mage) },
                    "No chance. That's ridiculous!", { it.overlays.closeWindows() })
        }
        dialogue.open()
    }

    fun talkToKlank(player: Player, klank: Npc) {
        val dialogue = player.newDialogue()
        val quest = UndergroundPassQuest
        if (quest.stage(player) == quest.DOLL_FOUND && !quest.has(player, quest.GAUNTLETS_GIVEN) &&
            !quest.owned(player, GAUNTLETS)) {
            dialogue.npc(KLANK, "I hear you mean to destroy Iban.",
                "Here. These will protect you from the Soulless.")
                .then {
                    if (canTrade(it, klank) && quest.stage(it) == quest.DOLL_FOUND && !quest.has(it, quest.GAUNTLETS_GIVEN) &&
                        quest.give(it, GAUNTLETS)) {
                        quest.mark(it, quest.GAUNTLETS_GIVEN)
                        it.sendMessage("Klank gives you a pair of gauntlets.")
                    }
                }.open()
            return
        }
        dialogue.npc(KLANK, "I make gauntlets that can withstand the bite", "of the Soulless. A pair costs 5,000 coins.")
            .options("I'll take a pair.", { buyGauntlets(it, klank) },
                "Take care, Klank.", { it.overlays.closeWindows() })
            .open()
    }

    private fun repairStaff(player: Player, mage: Npc) {
        if (!canTrade(player, mage)) return
        val inventory = player.inventory
        val slot = inventory.computeIndexForId(BROKEN_STAFF)
        if (slot < 0) {
            player.sendMessage("You need to bring the broken staff to the mage.")
            return
        }
        val payment = Item(Currency.COINS.id, REPAIR_PRICE)
        if (!inventory.contains(payment)) {
            player.sendMessage("You need 200,000 coins to repair the staff.")
            return
        }
        check(inventory.remove(payment))
        inventory.set(slot, Item(IbanStaff.STAFF))
        player.newDialogue().give(Item(IbanStaff.STAFF), "The mage repairs your staff and returns it to you.", false).open()
    }

    private fun buyGauntlets(player: Player, klank: Npc) {
        if (!canTrade(player, klank)) return
        val inventory = player.inventory
        val coins = inventory.computeAmountForId(Currency.COINS.id)
        if (coins < GAUNTLETS_PRICE) {
            player.sendMessage("You need 5,000 coins to buy Klank's gauntlets.")
            return
        }
        val gauntlets = Item(GAUNTLETS)
        if (!inventory.hasSpaceFor(gauntlets) && coins > GAUNTLETS_PRICE) {
            player.sendMessage("You need a free inventory space for the gauntlets.")
            return
        }
        check(inventory.remove(Item(Currency.COINS.id, GAUNTLETS_PRICE)))
        check(inventory.add(gauntlets))
        player.sendMessage("You pay Klank 5,000 coins for a pair of gauntlets.")
    }

    private fun canTrade(player: Player, npc: Npc): Boolean =
        player.state == EntityState.ACTIVE && player.isAlive && npc.state == EntityState.ACTIVE && npc.isAlive &&
            player.position.isWithinDistance(npc.position, 3)
}
