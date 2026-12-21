package game.skill.smithing.smeltOre

import api.predef.*
import api.predef.ext.*
import com.google.common.collect.ImmutableList
import game.skill.mining.Ore
import game.skill.smithing.BarType
import game.skill.smithing.Smithing
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator
import io.luna.game.model.mob.overlay.NumberInput

/**
 * An enum representing all types of ores that can be used with a furnace.
 *
 * @author lare96
 */
enum class SmeltOre(val barType: BarType, val useItem: Item) {
    TIN(barType = BarType.BRONZE,
        useItem = item("Tin ore")),
    COPPER(barType = BarType.BRONZE,
           useItem = item("Copper ore")),
    IRON(barType = BarType.IRON,
         useItem = item("Iron ore")),
    COAL(barType = BarType.STEEL,
         useItem = item("Coal")),
    SILVER(barType = BarType.SILVER,
           useItem = item("Silver ore")),
    GOLD(barType = BarType.GOLD,
         useItem = item("Gold ore")),
    MITHRIL(barType = BarType.MITHRIL,
            useItem = item("Mithril ore")),
    ADAMANTITE(barType = BarType.ADAMANT,
               useItem = item("Adamantite ore")),
    RUNITE(barType = BarType.RUNE,
           useItem = item("Runite ore"));

    companion object {
        val VALUES = ImmutableList.copyOf(values())
    }

    val useId = useItem.id
}

/**
 * Smelts the specified [barType] for [times] amount of times.
 */
fun smelt(plr: Player, barType: BarType, times: Int, furnace: GameObject) {
    plr.submitAction(SmeltAction(plr, barType, times, furnace))
}

/**
 * Smelts the specified [barType] for [times] amount of times if the [SmeltingInterface] is open.
 */
fun smeltFromMenu(plr: Player, barType: BarType, times: Int) {
    val menu = plr.overlays[SmeltingInterface::class] ?: return
    if (ClientPacketValidator.reaches(plr, menu.furnace, InteractionPolicy.STANDARD_SIZE)) {
        // Close the menu now, so another click in the same tick finds it shut and starts nothing.
        plr.overlays.closeWindows(false)
        smelt(plr, barType, times, menu.furnace)
    }
}

/**
 * Handles the make 1, make 5, make 10, and make X options for each bar type.
 */
fun smeltButtons(make1: Int, make5: Int, make10: Int, makeX: Int, barType: BarType) {
    button(make1) { smeltFromMenu(plr, barType, 1) }
    button(make5) { smeltFromMenu(plr, barType, 5) }
    button(make10) { smeltFromMenu(plr, barType, 10) }
    button(makeX) {
        if (SmeltingInterface::class in plr.overlays) {
            plr.overlays.open(object : NumberInput() {
                override fun input(player: Player?, value: Int) {
                    smeltFromMenu(plr, barType, value)
                }
            })
        }
    }
}

/**
 * Determines if [plr] has any ores in their inventory.
 */
fun hasAnyOres(plr: Player): Boolean {
    for (item in plr.inventory) {
        if (item != null && BarType.ORE_TO_BAR.containsKey(item.id)) {
            return true
        }
    }
    return false
}

/* Use ore on furnace to smelt all or click furnace to open interface. */
for (furnaceId in Smithing.FURNACE_OBJECTS) {
    useItem(Ore.PERFECT_GOLD_ORE).onObject(furnaceId) {
        plr.submitAction(SmeltAction(plr, BarType.GOLD, 28, gameObject, perfectGold = true))
    }
    for (ore in SmeltOre.VALUES) {
        useItem(ore.useId).onObject(furnaceId) { smelt(plr, ore.barType, 28, gameObject) }
    }

    object2(furnaceId) {
        if (hasAnyOres(plr)) {
            plr.overlays.open(SmeltingInterface(gameObject))
        }
    }
}

/* Smelt 1, 5, 10, X buttons for all bars. */
smeltButtons(make1 = 3987, make5 = 3986, make10 = 2807, makeX = 2414, barType = BarType.BRONZE)
smeltButtons(make1 = 3991, make5 = 3990, make10 = 3989, makeX = 3988, barType = BarType.IRON)
smeltButtons(make1 = 3995, make5 = 3994, make10 = 3993, makeX = 3992, barType = BarType.SILVER)
smeltButtons(make1 = 3999, make5 = 3998, make10 = 3997, makeX = 3996, barType = BarType.STEEL)
smeltButtons(make1 = 4003, make5 = 4002, make10 = 4001, makeX = 4000, barType = BarType.GOLD)
smeltButtons(make1 = 7441, make5 = 7440, make10 = 6397, makeX = 4158, barType = BarType.MITHRIL)
smeltButtons(make1 = 7446, make5 = 7444, make10 = 7443, makeX = 7442, barType = BarType.ADAMANT)
smeltButtons(make1 = 7450, make5 = 7449, make10 = 7448, makeX = 7447, barType = BarType.RUNE)
