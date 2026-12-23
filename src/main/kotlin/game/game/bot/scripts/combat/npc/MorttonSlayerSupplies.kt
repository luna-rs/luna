package game.bot.scripts.combat.npc

import api.bot.action.trading.BotFoodDemand
import api.bot.bank.BankFood
import api.bot.boss.BossFood
import game.content.mortMyre.MortMyre.DRUID_POUCH
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * Provisions for the surface Shade task, including the approach past Mort Myre's ghasts.
 *
 * @author lare96
 */
internal object MorttonSlayerSupplies {
    private const val POUCH_CHARGES = 4
    private const val BITE_HEALING = 7
    private const val COMBAT_HEALING = 70
    private const val SWAMP_RESERVE = 28
    private const val ARRIVAL_HEALING = 42
    private const val LEAVE_HEALING = 14

    private val combatFood = BankFood.Budget(BITE_HEALING, COMBAT_HEALING)

    private fun departurePolicy(charges: Int): BankFood.Budget =
        if (charges >= POUCH_CHARGES) combatFood else combatFood.copy(requiredHealing = COMBAT_HEALING + SWAMP_RESERVE)

    fun ownedReady(bot: Bot): Boolean =
        BankFood.plan(BankFood.stock(bot.inventory, bot.bank), departurePolicy(ownedCharges(bot))) != null

    fun hasPouchCharges(bot: Bot): Boolean = ownedCharges(bot) >= POUCH_CHARGES

    fun requestFood(bot: Bot) {
        val servings = departurePolicy(ownedCharges(bot)).requiredHealing / BITE_HEALING
        BotFoodDemand.request(bot, minimum = servings, minimumHeal = BITE_HEALING)
    }

    /**
     * Tries to pack owned pouch charges first. Failed or partial withdrawal still permits the larger food basket.
     */
    suspend fun withdraw(bot: Bot): Boolean {
        val missingCharges = minOf(POUCH_CHARGES - carriedCharges(bot), bot.bank.computeAmountForId(DRUID_POUCH))
        if (missingCharges > 0) bot.actionHandler.banking.withdrawUnnoted(Item(DRUID_POUCH, missingCharges))
        return BankFood.takeHealing(bot, departurePolicy(carriedCharges(bot)))
    }

    fun hasArrivalFood(bot: Bot): Boolean = carriedHealing(bot) >= ARRIVAL_HEALING

    fun hasCombatFood(bot: Bot): Boolean = carriedHealing(bot) >= LEAVE_HEALING

    /**
     * Rechecks supplies after the swamp, where ghasts may have spoiled food or spent pouch charges.
     */
    suspend fun readyOnArrival(bot: Bot): Boolean {
        if (!hasArrivalFood(bot)) return false
        val safeHealth = maxOf(bot.totalHealth / 2, minOf(8, bot.totalHealth))
        if (bot.health >= safeHealth) return true
        return BossFood.eat(bot, combatFood) && bot.health >= safeHealth && hasArrivalFood(bot)
    }

    private fun ownedCharges(bot: Bot): Int =
        carriedCharges(bot) + bot.bank.computeAmountForId(DRUID_POUCH).coerceAtMost(POUCH_CHARGES)

    private fun carriedCharges(bot: Bot): Int = bot.inventory.computeAmountForId(DRUID_POUCH).coerceAtMost(POUCH_CHARGES)

    private fun carriedHealing(bot: Bot): Int = BankFood.carriedHealing(bot, combatFood)
}
