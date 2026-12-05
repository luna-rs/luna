package game.bot.scripts.tools

import api.bot.action.BotSupplyPurchase
import api.bot.action.tools.BotTools
import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotMarketExperience
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePrice
import api.bot.action.trading.BotTradePurpose
import api.bot.script.DynamicBotScript
import api.bot.webwalk.walk.WebWalker
import api.predef.ext.totalItemAmount
import game.bot.scripts.trading.TradeBotScript
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotTools.Way.TOOL_MARKET] session: buys [tool] from players at [market], where a seller stood with it when the
 * errand was planned.
 *
 * The bot records the upgrade the way the gathering scripts do, so the trade code knows the want, then goes to the
 * market and buys with a buying advert, waiting a few minutes in case the seller has moved on. The market is the one
 * the seller stands at, not the nearest.
 *
 * The bid starts from what the bot last paid for the tool, else the guide price with its usual premium, and never goes
 * above what the bot spends on a tool or [BotTools.PRICE_FACTOR] times the guide price.
 *
 * @author TheLining
 */
class BuyToolAtMarketScript(bot: Bot, private val tool: Int, private val skill: Int,
                            private val market: BotMarketplace) : DynamicBotScript(bot) {

    companion object {

        /**
         * How long a bot waits at the market once there.
         */
        private val WAIT = 3.minutes

        /**
         * The time allowed for a bank stop for coins on the way.
         */
        private val BANK_STOP = 2.minutes

        /**
         * The milliseconds in one unit of the walker's trip cost on foot: a second, with the 90th centile at 1.2.
         */
        private const val TICK = 1_200L

        /**
         * How long the want stays recorded for the trade code.
         */
        private const val WANT_MILLIS = 30 * 60_000L
    }

    /**
     * Whether the trade has been started.
     */
    private var traded = false

    override suspend fun run(): Boolean {
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        if (isTerminated()) return true
        if (bot.totalItemAmount(tool) > 0 || traded) return done()
        if (!allowed() || !BotSupplyPurchase(bot, handler).safe()) return interrupted()
        record()
        val walk = try {
            WebWalker.planAsync(bot, market.arrival).await()?.cost
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return done()
        val trade = trade(walk) ?: return done()
        if (!allowed()) return interrupted()
        traded = true
        bot.scriptStack.pushHead(trade)
        return false
    }

    /**
     * @return Whether the script is finished: a pause is not the end, the script runs again once the bot is back.
     */
    private fun interrupted(): Boolean {
        if (isPaused() && !isTerminated()) return false
        return done()
    }

    /**
     * Lets the trade code know the bot wants [tool], and keeps the best tool it owns as the working one.
     */
    private fun record() {
        val order = BotTools.family(skill)
        val usable = order.filter { BotGearDemand.usableNow(bot, it) }
        val place = usable.indexOf(tool)
        val satisfying = if (place < 0) listOf(tool) else usable.take(place + 1)
        val owned = usable.firstOrNull { bot.totalItemAmount(it) > 0 }
        BotTradeIntentions.recordToolUpgrade(bot, order.toSet(), tool, satisfying, retained = owned,
            activeForMillis = WANT_MILLIS)
    }

    /**
     * @return The trade that buys one [tool] at [market], or `null` if there is nothing to bid.
     */
    private fun trade(walk: Double): TradeBotScript? {
        val guide = bot.world.economy.getPrice(tool)
        val ceiling = minOf(BotGearDemand.allowance(bot).toLong(), if (guide < 1L) Long.MAX_VALUE else
            guide * BotTools.PRICE_FACTOR)
        val seller = TradeBotScript.carriedSupply(bot, setOf(tool), listOf(market)).firstOrNull { it.id == tool }
        val paid = bot.memory.knowHow.paid(tool)
        val start = if (paid > 0L) paid else BotTradePrice.computePriceStrategy(bot).applyBuy(guide)
        val bid = if (start < 1L) 0L else BotMarketExperience.buy(bot, tool, start, ceiling)
        val price = maxOf(bid, seller?.unitPrice ?: 0L).coerceAtMost(ceiling)
        if (price < 1L) return null
        val now = System.currentTimeMillis()
        val stay = (walk * TICK).toLong().milliseconds + BANK_STOP + WAIT
        bot.log("Tools: buying ${BotTools.name(tool)} at ${market.name.lowercase()} for up to $price.")
        return TradeBotScript(bot, BotTradePurpose.BUY, market, stay,
            purchaseTarget = Item(tool, bot.totalItemAmount(tool) + 1),
            purchasePrice = price, purchaseDeadline = now + stay.inWholeMilliseconds)
    }

    private fun done(): Boolean {
        BotTools.concluded(bot)
        bot.log("Tools: ${if (bot.totalItemAmount(tool) > 0) "got" else "did not get"} ${BotTools.name(tool)} at the market.")
        return true
    }
}
