package game.bot.scripts.trading

import api.bot.script.DynamicBotScript
import api.bot.action.BotSupplySources
import api.predef.ext.totalItemAmount
import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotTradeIntentions
import engine.bot.gear.BotGearProgression
import engine.controllers.Controllers.inWilderness
import io.luna.game.model.mob.bot.Bot

/**
 * Makes one bounded shopping attempt for recently unlocked gear after the current activity finishes.
 * Unavailable upgrades remain on the wanted list for later merchanting decisions.
 *
 * @author lare96
 */
class ObtainGearBotScript(bot: Bot, ids: Collection<Int>, private val stockTarget: Int? = null) : DynamicBotScript(bot) {

    /**
     * Gear discovered while this errand is pending, in discovery order.
     */
    private val wanted = LinkedHashSet(ids)

    /**
     * Updates the pending upgrades without scheduling another trip or retaining superseded gear.
     */
    fun replace(ids: Collection<Int>) {
        wanted.clear()
        wanted.addAll(ids)
    }

    override suspend fun run(): Boolean {
        if (bot.inWilderness()) return true
        val attempt = wanted.toSet()
        if (stockTarget != null) {
            val id = attempt.singleOrNull() ?: return true
            val missing = stockTarget - bot.totalItemAmount(id)
            val budget = BotGearDemand.equipmentAllowance(bot)
            val ceiling = minOf(budget.toLong(), BotGearDemand.priceCeiling(bot, id))
            if (missing > 0 && ceiling > 0 && BotGearDemand.usableNow(bot, id) &&
                (id in BotTradeIntentions.generatedEquipmentTargets(bot) ||
                    BotTradeIntentions.hasLiteralSupplyDemand(bot, id))) {
                val quote = BotSupplySources.reachableQuote(bot, id, missing)
                if (quote != null && quote.quantity >= missing && quote.maximumUnitPrice <= ceiling &&
                    quote.totalCoins <= budget) handler.shop.obtainWantedItems(mapOf(id to stockTarget), budget,
                    mapOf(id to quote.maximumUnitPrice))
            }
            return true
        }
        val missing = BotGearProgression.refreshUpgrades(bot, attempt)
        if (missing.isNotEmpty()) {
            val targets = BotTradeIntentions.generatedEquipmentTargets(bot)
            val selected = (targets + missing.filter { BotTradeIntentions.hasLiteralSupplyDemand(bot, it) }).toSet()
            val coins = BotGearDemand.equipmentAllowance(bot)
            val ceilings = selected.mapNotNull { id ->
                val ceiling = minOf(coins.toLong(), BotGearDemand.priceCeiling(bot, id)).toInt()
                BotGearDemand.sourcePrice(bot, id, ceiling)?.let { id to it }
            }.toMap()
            if (ceilings.isNotEmpty()) handler.shop.obtainWantedItems(ceilings.keys.associateWith { 1 }, coins, ceilings)
        }
        wanted.removeAll(attempt)
        return wanted.isEmpty()
    }
}
