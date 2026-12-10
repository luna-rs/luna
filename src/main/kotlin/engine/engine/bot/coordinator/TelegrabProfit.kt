package engine.bot.coordinator

import api.bot.action.trading.ProfitGatheringDemand
import api.bot.script.ProfitGatheringGoal
import api.bot.script.productionRuneCosts
import api.bot.zone.SubZone
import api.predef.magic
import game.bot.scripts.skills.TelegrabBotScript
import game.skill.magic.telekineticGrab.TelekineticGrabAction
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Selects a Telekinetic Grab route for general profit or profit skilling.
 *
 * @author lare96
 */
internal object TelegrabProfit {
    fun select(bot: Bot, duration: Duration): TelegrabBotScript? {
        if (bot.magic.staticLevel < TelekineticGrabAction.LEVEL) return null
        val costs = bot.productionRuneCosts(TelekineticGrabAction.REQUIREMENTS)
            .sumOf { bot.world.economy.getTotalPrice(it) }.coerceAtLeast(0)
        val wine = TelegrabBotScript(bot, TelegrabBotScript.WINE, true, duration,
            TelegrabBotScript.wineZones(bot, profit = true))
        val ring = TelegrabBotScript(bot, TelegrabBotScript.RUBY_RING, true, duration,
            mutableListOf(SubZone.VARROCK_BANK_BASEMENT), ownedRunesOnly = true)
        val nature = if (bot.personality.isConfident || !bot.preferences.isSkiller && bot.preferences.pk != null) {
            TelegrabBotScript(bot, TelegrabBotScript.NATURE_RUNE, true, duration,
                mutableListOf(SubZone.WILDERNESS_NATURE_RUNE_ISLAND), ownedRunesOnly = true)
        } else null
        val candidates = listOfNotNull(wine to 15.0, ring to 500.0, nature?.let { it to 100.0 })
        val quotes = buildMap {
            for ((script, respawnTicks) in candidates) {
                if (script.zones.isEmpty() || !script.isEligible()) continue
                val units = script.minimumYield()
                val quote = ProfitGatheringDemand.quote(bot, script.itemId, ticks = respawnTicks / units,
                    unitCost = costs.toDouble() / units, marketOnly = true) ?: continue
                if (quote.quantity >= units) put(script, quote)
            }
        }
        val selected = ProfitGatheringDemand.select(bot, quotes)
            ?: return wine.takeIf { it.zones.isNotEmpty() && it.isEligible() }
        return selected.also { it.profitGathering = ProfitGatheringGoal.create(bot, quotes.getValue(it), duration) }
    }
}
