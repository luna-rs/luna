package game.skill.smithing.smithBar

import game.content.legendsQuest.LegendsWater

import api.predef.*
import api.predef.ext.*
import game.skill.smithing.BarType
import game.skill.smithing.Smithing
import io.luna.game.event.impl.WidgetItemClickEvent.*
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator

/**
 * Looks up the first [BarType] found in the player's inventory.
 */
fun lookupBar(player: Player): BarType? {
    for (item in player.inventory) {
        if (item != null) {
            val bar = BarType.ID_TO_BAR[item.id]
            if(bar == BarType.SILVER || bar == BarType.GOLD) {
                continue
            }
            if (bar != null && player.smithing.level >= bar.level) {
                return bar
            }
        }
    }
    player.sendMessage("You don't have any metal bars which you have the required level to use.")
    return null
}

/**
 * Starts the [SmithAction] based on the supplied [id] and [amount] of actions.
 */
fun smith(plr: Player, widget: Int, slot: Int, id: Int, amount: Int) {
    val menu = plr.overlays[SmithingInterface::class] ?: return
    val smithItem = SmithingTable.ID_TO_ITEM[id] ?: return
    val smithTable = SmithingTable.ID_TO_TABLE[id] ?: return
    if (smithItem.barType != menu.usingBar || smithTable.widgetId != widget || smithTable.slotId != slot ||
        !ClientPacketValidator.reaches(plr, menu.anvil, InteractionPolicy.STANDARD_SIZE)) return
    // Close the menu now, so another click in the same tick finds it shut and starts nothing.
    plr.overlays.closeWindows(false)
    plr.submitAction(SmithAction(plr, smithTable, smithItem, amount, menu.anvil))
}

/* Intercept widget clicks to start smithing actions. */
on(WidgetItemFirstClickEvent::class)
    .filter { SmithingInterface::class in plr.overlays }
    .then { smith(plr, widgetId, index, itemId, 1) }

on(WidgetItemSecondClickEvent::class)
    .filter { SmithingInterface::class in plr.overlays }
    .then { smith(plr, widgetId, index, itemId, 5) }

on(WidgetItemThirdClickEvent::class)
    .filter { SmithingInterface::class in plr.overlays }
    .then { smith(plr, widgetId, index, itemId, 10) }

/* Intercept events to use hammer and bars on anvils. */
for (anvil in Smithing.ANVIL_OBJECTS) {
    useItem(Smithing.HAMMER).onObject(anvil) {
        val bar = lookupBar(plr)
        if (bar != null) {
            plr.overlays.open(SmithingInterface(bar, gameObject))
        }
    }
    for (bar in BarType.VALUES) {
        useItem(bar.id).onObject(anvil) {
            if (bar.id == LegendsWater.GOLD_BAR) LegendsWater.forge(plr, gameObject)
            else plr.overlays.open(SmithingInterface(bar, gameObject))
        }
    }
}
