package api.bot.action

import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotTradeIntentions
import api.bot.script.BotScript.ActionSafety
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.item.weaponPoison.CleaningCloth
import game.item.weaponPoison.PoisonableWeapon
import game.item.weaponPoison.WeaponPoison
import io.luna.game.model.EntityState
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.EquipmentPoisonDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration.Companion.seconds

/**
 * Upgrades a bot's selected melee weapon with owned poison before equipping it for combat.
 *
 * @author lare96
 */
internal object BotWeaponPoison {
    /**
     * A single treatment for the weapon already selected by the combat loadout.
     *
     * @author lare96
     */
    data class Upgrade(val input: Int, val weapon: PoisonableWeapon, val poison: WeaponPoison) {
        val output: Int get() = poison.poisonedForm(weapon)
        val needsCloth: Boolean get() = input != weapon.base
    }

    /**
     * Chooses the strongest real improvement, using the same severity definitions as native combat.
     */
    fun upgradeFor(id: Int, available: (Int) -> Boolean, equippable: (Int) -> Boolean): Upgrade? {
        val weapon = PoisonableWeapon.BASE_TO_WEAPON[id] ?: PoisonableWeapon.POISONED_TO_WEAPON[id] ?: return null
        if (weapon.type.ammunition) return null
        val strength = severity(id)
        return WeaponPoison.entries.asSequence().filter { available(it.id) }.map { Upgrade(id, weapon, it) }
            .filter { severity(it.output) > strength && equippable(it.output) }.maxByOrNull { severity(it.output) }
    }

    /**
     * Reuses an equivalent coated weapon when the account already owns one.
     */
    fun preferredOwnedForm(bot: Bot, id: Int): Int {
        val weapon = PoisonableWeapon.BASE_TO_WEAPON[id] ?: PoisonableWeapon.POISONED_TO_WEAPON[id] ?: return id
        val currentSeverity = severity(id)
        return WeaponPoison.entries.map { it.poisonedForm(weapon) }
            .filter { severity(it) > currentSeverity && bot.itemTracker.contains(it) && canEquipForm(bot, id, it) }
            .maxByOrNull(::severity) ?: id
    }

    /**
     * Withdraws one dose and, for an upgrade of a coated weapon, one reusable cloth.
     */
    suspend fun collect(bot: Bot, id: Int, allowed: () -> Boolean): Upgrade? {
        if (!permitted(bot, allowed)) return null
        val carried = id in bot.inventory
        if (!carried && bot.equipment[Equipment.WEAPON]?.id != id) return null
        fun available(item: Int) = item in bot.inventory || bot.bank.isOpen && item in bot.bank
        val upgrade = upgradeFor(id, ::available) { output -> canEquipForm(bot, id, output) }
        if (upgrade == null) {
            val basic = WeaponPoison.WEAPON_POISON.id
            if (!bot.itemTracker.contains(basic) &&
                upgradeFor(id, { it == basic }) { output -> canEquipForm(bot, id, output) } != null) {
                BotTradeIntentions.recordStockTarget(bot, basic, 1)
            }
            return null
        }
        if (upgrade.needsCloth && !available(CleaningCloth.CLOTH)) {
            BotTradeIntentions.recordStockTarget(bot, CleaningCloth.CLOTH, 1)
            return null
        }
        val missing = listOfNotNull(upgrade.poison.id, CleaningCloth.CLOTH.takeIf { upgrade.needsCloth })
            .filterNot { it in bot.inventory }.map(::Item)
        val space = if (carried) missing else missing + Item(id)
        if (!bot.inventory.hasSpaceForAll(space)) return null
        for (supply in missing) {
            if (!bot.actionHandler.banking.withdrawUnnoted(supply) { permitted(bot, allowed) } ||
                supply.id !in bot.inventory) return null
        }
        return upgrade
    }

    /**
     * Treats one exact slot and returns the weapon that physically remains there if either click fails.
     */
    suspend fun apply(bot: Bot, upgrade: Upgrade, allowed: () -> Boolean): Int {
        val inventory = bot.inventory
        fun ready() = permitted(bot, allowed) && upgrade.poison.id in inventory &&
            (!upgrade.needsCloth || CleaningCloth.CLOTH in inventory)
        if (!ready()) return upgrade.input
        val handler = bot.actionHandler
        if (upgrade.input !in inventory && (bot.equipment[Equipment.WEAPON]?.id != upgrade.input ||
                !handler.equipment.unequip(Equipment.WEAPON))) return upgrade.input
        val slot = inventory.computeIndexForId(upgrade.input)
        if (slot < 0 || !ready()) return upgrade.input
        val base = upgrade.weapon.base
        if (upgrade.needsCloth) {
            if (!handler.inventory.useItem(CleaningCloth.CLOTH).onItem(upgrade.input, slot) ||
                !waitFor(3.seconds) { inventory[slot]?.id == base }) {
                return if (inventory[slot]?.id == base) base else upgrade.input
            }
        }
        if (ready() && handler.inventory.useItem(upgrade.poison.id).onItem(base, slot)) {
            waitFor(3.seconds) { inventory[slot]?.id == upgrade.output }
        }
        return inventory[slot]?.id?.takeIf { it == upgrade.output || it == base } ?: upgrade.input
    }

    /**
     * Gives an already-coated piece of compatible ammunition its native poison strength.
     */
    fun severity(id: Int): Int = EquipmentPoisonDefinition.ALL.get(id).orElse(null)?.severity ?: 0

    private fun canEquipForm(bot: Bot, input: Int, output: Int): Boolean {
        val type = WeaponDefinition.ALL.get(input).orElse(null)?.type ?: return false
        return WeaponDefinition.ALL.get(output).orElse(null)?.type == type &&
            EquipmentDefinition.ALL.get(output).orElse(null)?.let {
                it.index == Equipment.WEAPON && it.meetsAllRequirements(bot)
            } == true
    }

    private fun permitted(bot: Bot, allowed: () -> Boolean) = allowed() &&
        bot.state == EntityState.ACTIVE && !bot.client.isPendingLogout && ActionSafety.NON_COMBAT.allows(bot)
}
