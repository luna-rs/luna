package game.bot.scripts.food

import engine.bot.coordinator.skill.OwnedRestock
import api.bot.action.BotSupplyPurchase
import api.bot.action.food.BotFood
import api.bot.action.trading.BotFoodDemand
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePurpose
import api.bot.script.DynamicBotScript
import api.bot.webwalk.walk.WebWalker
import api.predef.ext.totalItemAmount
import api.predef.itemName
import game.bot.scripts.trading.TradeBotScript
import game.player.item.consume.food.Food
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotFood.Way.FOOD_MARKET] session: buys up to [needed] bites of food that counts from players at a market.
 *
 * The bot first asks for food the way the trade code knows it, with its amount and its counting floor. Then it goes
 * to the nearest market with a free trading spot, buys from sellers already there, and waits with a buying advert.
 * Still short, it walks on to Varrock or Falador park and waits again. A [quick] buyer, one that acts on impulse,
 * only buys what sellers at the nearest market already have, and leaves after a minute.
 *
 * Each stop is a marketplace trade for one food: the best value a seller there has, or else the food the request
 * prefers. The bid starts from what the bot last paid for it ([BotFood.bid]).
 *
 * @author TheLining
 */
class BuyFoodAtMarketScript(bot: Bot, private val needed: Int, private val quick: Boolean) : DynamicBotScript(bot) {

    companion object {

        /**
         * How long a bot waits at a market once there.
         */
        private val WAIT = 5.minutes

        /**
         * How long a quick buyer stays at a market once there.
         */
        private val QUICK_WAIT = 1.minutes

        /**
         * The time allowed for a bank stop for coins on the way.
         */
        private val BANK_STOP = 2.minutes

        /**
         * The milliseconds in one unit of the walker's trip cost: a tick while running.
         */
        private const val TICK = 600L

        /**
         * How many of the nearest markets with room have their walk planned.
         */
        private const val NEAREST = 3

        /**
         * The markets a bot walks on to when the first had no food for it: the busiest.
         */
        private val BUSIEST = listOf(BotMarketplace.VARROCK, BotMarketplace.FALADOR_PARK)

        /**
         * How far above the guide price a quick buyer looks at sellers' food, as a buyer short of food pays.
         */
        private const val PRICE_FACTOR = 10L

        /**
         * @return Whether the bot can try a market: for a [quick] buyer, a seller at the nearest market with room has
         * food that counts at a price it pays; for anyone else, it has the coins for a trip of food that counts at
         * the guide price.
         */
        fun mayTry(bot: Bot, quick: Boolean): Boolean {
            if (!BotSupplyPurchase(bot, bot.actionHandler).safe()) return false
            val market = BotMarketplace.entries.sortedBy { it.arrival.computeLongestDistance(bot.position) }
                .firstOrNull { it.hasAvailableTradingSpot(bot) } ?: return false
            val ids = BotFood.countedIds(bot)
            val coins = allowance(bot)
            if (quick) {
                return TradeBotScript.carriedSupply(bot, ids, listOf(market)).any {
                    val guide = bot.world.economy.getPrice(it.id)
                    it.unitPrice <= coins && (guide < 1L || it.unitPrice <= guide * PRICE_FACTOR)
                }
            }
            return ids.any {
                val guide = bot.world.economy.getPrice(it)
                guide > 0 && guide * pieces(it, BotFood.MONSTER_TRIP) <= coins
            }
        }

        /**
         * @return The coins the bot spends on food: its usual share for buying, of what it carries and banks.
         */
        private fun allowance(bot: Bot): Long = (BotSupplyPurchase(bot, bot.actionHandler).coins() *
            BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong()

        /**
         * @return The pieces of [id] that make up [bites] bites.
         */
        private fun pieces(id: Int, bites: Int): Int {
            val each = BotFood.bites(id)
            return (bites + each - 1) / each
        }
    }

    /**
     * The bites of food that counts the bot had when the session began.
     */
    private val had = BotFood.count(bot)

    /**
     * The markets visited so far.
     */
    private val visited = ArrayList<BotMarketplace>()

    override suspend fun run(): Boolean {
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        val got = BotFood.count(bot) - had
        val stops = if (quick) 1 else 2
        if (got >= needed || visited.size >= stops || !allowed() || !BotSupplyPurchase(bot, handler).safe()) {
            return done(got)
        }
        val preferred = BotTradeIntentions.requestFood(bot, (needed - got).coerceIn(1, 28), BotFood.leastHeal(bot))
            ?: return done(got)
        if (OwnedRestock.food(bot, needed - got)) return true
        val (market, walk) = (if (visited.isEmpty()) nearest() else onward()) ?: return done(got)
        visited += market
        val trade = trade(market, walk, needed - got, preferred) ?: return done(got)
        if (!allowed()) return true
        bot.scriptStack.pushHead(trade)
        return false
    }

    /**
     * @return The nearest market with room by the walker's trip cost, of the [NEAREST] nearest in a straight line,
     * and that cost.
     */
    private suspend fun nearest(): Pair<BotMarketplace, Double>? =
        cheapest(BotMarketplace.entries.filter { it.hasAvailableTradingSpot(bot) }
            .sortedBy { it.arrival.computeLongestDistance(bot.position) }.take(NEAREST))

    /**
     * @return The nearer of Varrock and Falador park, if not visited and with room, and its trip cost.
     */
    private suspend fun onward(): Pair<BotMarketplace, Double>? =
        cheapest(BUSIEST.filter { it !in visited && it.hasAvailableTradingSpot(bot) })

    private suspend fun cheapest(markets: List<BotMarketplace>): Pair<BotMarketplace, Double>? =
        markets.map { it to WebWalker.planAsync(bot, it.arrival) }.mapNotNull { (market, plan) ->
            val cost = try {
                plan.await()?.cost
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            cost?.let { market to it }
        }.minByOrNull { it.second }

    /**
     * @return The trade that buys [missing] bites at [market]: the best value a seller there has at a price the bot
     * pays, or else [preferred] at the bot's bid. A [quick] buyer takes only a seller's food.
     */
    private fun trade(market: BotMarketplace, walk: Double, missing: Int, preferred: Food): TradeBotScript? {
        val ids = BotFood.countedIds(bot).filterTo(HashSet()) { BotFoodDemand.handles(bot, it) }
        val seller = TradeBotScript.carriedSupply(bot, ids, listOf(market))
            .filter { it.unitPrice <= BotFoodDemand.priceCeiling(bot, it.id, pieces(it.id, missing)) }
            .minByOrNull { it.unitPrice.toDouble() / BotFoodDemand.remainingHealing(it.id) }
        if (seller == null && quick) {
            bot.log("Food: no seller at ${market.name.lowercase()} has food for it.")
            return null
        }
        val id = seller?.id ?: preferred.id
        val ceiling = BotFoodDemand.priceCeiling(bot, id, pieces(id, missing))
        val price = maxOf(BotFood.bid(bot, id), seller?.unitPrice ?: 0L).coerceAtMost(ceiling)
        if (price < 1L) return null
        val now = System.currentTimeMillis()
        val stay = (walk * TICK).toLong().milliseconds + BANK_STOP + if (quick) QUICK_WAIT else WAIT
        val amount = pieces(id, missing)
        bot.log("Food: buying $amount ${itemName(id)} at ${market.name.lowercase()} for up to $price each.")
        return TradeBotScript(bot, BotTradePurpose.BUY, market, stay,
            purchaseTarget = Item(id, bot.totalItemAmount(id) + amount),
            purchasePrice = price, purchaseDeadline = now + stay.inWholeMilliseconds)
    }

    private fun done(got: Int): Boolean {
        bot.log("Food: got ${got.coerceAtLeast(0)} of $needed bites at markets.")
        return true
    }
}
