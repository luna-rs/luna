package engine.bot.coordinator.skill

import api.bot.action.trading.ProfitGatheringDemand
import api.bot.action.trading.GatheringLiquidity
import api.bot.script.BotScript
import api.bot.script.ProfitGatheringGoal
import api.bot.script.VoidBotScript
import api.bot.zone.SubZone
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * An eligible native gathering job and its demand quote. Only the chosen job promises supply.
 *
 * @author lare96
 */
internal class GatheringOpportunity(
    val quote: ProfitGatheringDemand.Quote,
    private val locations: List<SubZone>,
    private val bot: Bot,
    private val duration: Duration,
    private val outputs: Set<Int> = setOf(quote.itemId),
    private val reorder: Boolean = false,
    private val script: (Duration, MutableList<SubZone>) -> BotScript
) {
    fun start(zones: MutableList<SubZone>, maximumDuration: Duration = duration): BotScript {
        val destinations = when {
            !reorder -> locations
            bot.personality.isDextrous -> locations.sortedBy { bot.position.computeLongestDistance(it.inside) }
            else -> locations.shuffled()
        }
        zones.clear()
        zones.addAll(destinations)
        val time = minOf(duration, maximumDuration)
        quote.shortage?.let { shortage ->
            val working = ProfitGatheringGoal.workingStock(bot, quote.itemId)
            val surplus = minOf(quote.quantity, GatheringLiquidity.surplusTarget(working, shortage.multiplier, quote.itemId))
            val amount = ProfitGatheringGoal.restockAmount(ProfitGatheringGoal.physical(bot, quote.itemId),
                working, surplus)
            if (amount == 0) return VoidBotScript(bot)
            val productiveTime = (amount * shortage.ticksPerUnit * 900.0)
                .coerceAtMost(6.hours.inWholeMilliseconds.toDouble()).toLong().milliseconds
            val extended = maxOf(time * shortage.multiplier, productiveTime + 10.minutes).coerceAtMost(6.hours)
            return script(extended, zones).also {
                it.profitGathering = ProfitGatheringGoal.restock(bot, quote.copy(quantity = surplus), working, amount, extended)
            }
        }
        return script(time, zones).also {
            it.profitGathering = ProfitGatheringGoal.create(bot, quote, time, outputs)
        }
    }
}
