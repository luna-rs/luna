package game.bot.scripts.food

import engine.bot.coordinator.skill.OwnedRestock
import api.bot.action.BotActionHandler
import api.bot.action.BotSupplyPurchase
import api.bot.action.food.BotFood
import api.bot.action.trading.BotFoodDemand
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePurpose
import api.bot.bank.BankFetch
import api.bot.script.DynamicBotScript
import api.bot.webwalk.walk.WebWalker
import game.player.item.consume.food.Food
import io.luna.game.model.Position
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotFood.Way.FOOD_SHOP] session, or with [bulk] the [BotFood.Way.FOOD_BULK] one: buys up to [needed] bites of
 * food that counts at a shop.
 *
 * Of the three nearest shops that stock such food at a price the bot pays, the one with the cheapest walk is used if
 * that walk is within the [Trip]'s budget: a short walk, or for a bulk trip a longer one to a shop that stocks
 * plenty. A bot carrying too few coins takes them from its bank first. It buys the best healing for its coins first,
 * and as much as fits in its inventory, and remembers what it paid.
 *
 * @author TheLining
 */
class BuyFoodNearbyScript(bot: Bot, private val needed: Int, private val bulk: Boolean = false) :
    DynamicBotScript(bot) {

    companion object {

        /**
         * How far a bot goes for food at a shop.
         *
         * @property walk The longest walk, as the walker's trip cost: ticks while running.
         * @property stock The least a shop must stock of one food that counts.
         * @property visit How long the bank, the walk and the buy may take together.
         */
        private class Trip(val walk: Double, val stock: Int, val visit: Duration) {

            /**
             * The furthest a shop's seller can be in a straight line and still be in [walk], running two tiles a
             * tick.
             */
            val reach = (walk * 2).toInt()
        }

        /**
         * A short walk, about a minute and a half, to any shop with food.
         */
        private val NEARBY = Trip(150.0, 1, 4.minutes)

        /**
         * A trip of up to about six minutes to a shop stocking plenty of one food.
         */
        private val BULK = Trip(600.0, 10, 10.minutes)

        /**
         * How many of the nearest shops have their walk planned.
         */
        private const val NEAREST = 3

        /**
         * How far above the guide price a bot short of food pays at a shop, as a market buyer under its minimum does.
         */
        private const val PRICE_FACTOR = 10L

        /**
         * One food a shop sells.
         *
         * @property id The food's id.
         * @property price The price of one now.
         * @property healing What one heals in all its bites.
         * @property stock The number available to buy.
         */
        private class Offer(val id: Int, val price: Int, val healing: Int, val stock: Int)

        /**
         * A shop that stocks food that counts, and the seller nearest the bot.
         */
        private class Stall(val shop: Shop, val seller: Position, val distance: Int)

        /**
         * @return Whether a shop that stocks food that counts, at a price the bot pays, is within reach in a straight
         * line: a short walk, or with [bulk] a longer one to a shop stocking plenty. The walk itself is planned when
         * the session runs.
         */
        fun mayTry(bot: Bot, bulk: Boolean = false): Boolean =
            BotSupplyPurchase(bot, bot.actionHandler).safe() && stalls(bot, if (bulk) BULK else NEARBY).isNotEmpty()

        /**
         * Buys up to [needed] bites at the nearest shop within a short walk, or with [bulk] a longer one to a shop
         * stocking plenty.
         *
         * @return Whether it bought any.
         */
        suspend fun buy(bot: Bot, handler: BotActionHandler, needed: Int, allowed: () -> Boolean,
                        bulk: Boolean = false): Boolean {
            val trip = if (bulk) BULK else NEARBY
            return withTimeoutOrNull(trip.visit) { visit(bot, handler, needed, allowed, trip) } == true
        }

        private suspend fun visit(bot: Bot, handler: BotActionHandler, needed: Int, allowed: () -> Boolean,
                                  trip: Trip): Boolean {
            val purchase = BotSupplyPurchase(bot, handler)
            fun safe() = allowed() && purchase.safe()
            if (needed <= 0 || !safe()) return false
            if (trip === BULK) BotTradeIntentions.requestFood(bot, needed.coerceIn(1, 28), BotFood.leastHeal(bot))
            val planned = stalls(bot, trip).map { it to WebWalker.planAsync(bot, it.seller) }
            val stall = planned.mapNotNull { (stall, plan) ->
                val cost = try {
                    plan.await()?.cost
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                cost?.takeIf { it <= trip.walk }?.let { stall to it }
            }.minByOrNull { it.second }?.first
            if (stall == null) {
                bot.log(if (trip === BULK) "Food: no shop stocking plenty of food within a trip." else
                    "Food: no shop with food within a short walk.")
                return false
            }
            val shop = stall.shop
            val ids = BotFood.countedIds(bot)
            var budget = allowance(bot)
            val wanted = minOf(budget, cost(shop, offers(bot, shop, ids, budget), needed))
            val carried = bot.inventory.computeAmountForId(Currency.COINS.id).toLong()
            if (carried < wanted || bot.inventory.computeRemainingSize() < minOf(needed, 27)) {
                // As many of the coins wanted as the bot owns.
                val coins = minOf(wanted, carried + bot.bank.computeAmountForId(Currency.COINS.id)).toInt()
                if (!BankFetch.fetch(bot, BankFetch.Route.OrHome, allowed = ::safe) {
                    take(Currency.COINS.id, coins)
                    bankRest()
                }.fetched || !safe()) return false
            }
            if (handler.shop.travelToShop(shop, ::safe) == null) return false
            var got = 0
            try {
                for (offer in offers(bot, shop, ids, budget)) {
                    if (got >= needed || !safe() || !handler.shop.canTradeWith(shop)) break
                    val bites = BotFood.bites(offer.id)
                    val coins = bot.inventory.computeAmountForId(Currency.COINS.id)
                    val wallet = minOf(budget, coins.toLong()).toInt()
                    if (wallet < offer.price) continue
                    val before = bot.inventory.computeAmountForId(offer.id)
                    handler.shop.buyUpTo(shop, offer.id, (needed - got + bites - 1) / bites, wallet)
                    val spent = (coins - bot.inventory.computeAmountForId(Currency.COINS.id)).coerceAtLeast(0)
                    val pieces = (bot.inventory.computeAmountForId(offer.id) - before).coerceAtLeast(0)
                    if (spent > 0 && pieces > 0) bot.memory.knowHow.traded(offer.id, spent.toLong() / pieces, true)
                    budget -= spent
                    got += pieces * bites
                }
            } finally {
                bot.overlays.closeWindows()
            }
            bot.log("Food: bought $got of $needed bites at ${shop.name}.")
            return got > 0
        }

        /**
         * @return The three nearest shops that stock enough of a food that counts, at a price the bot pays, within the
         * [trip]'s reach.
         */
        private fun stalls(bot: Bot, trip: Trip): List<Stall> {
            val ids = BotFood.countedIds(bot)
            val coins = allowance(bot)
            if (coins < 1) return emptyList()
            return bot.world.shops.values().asSequence()
                .filter { it.currency == Currency.COINS && it.npcSellers.isNotEmpty() }
                .filter { offers(bot, it, ids, coins, trip.stock).isNotEmpty() }
                .mapNotNull { shop -> seller(bot, shop)?.let { Stall(shop, it, bot.position.computeLongestDistance(it)) } }
                .filter { it.distance <= trip.reach }
                .sortedBy { it.distance }.take(NEAREST).toList()
        }

        /**
         * @return The coins the bot spends on food: its usual share for buying, of what it carries and banks.
         */
        private fun allowance(bot: Bot): Long = (BotSupplyPurchase(bot, bot.actionHandler).coins() *
            BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong()

        /**
         * @return Where the shop's seller nearest the bot stands, or `null` if none is in the world.
         */
        private fun seller(bot: Bot, shop: Shop): Position? {
            var nearest: Position? = null
            fun consider(position: Position) {
                if (nearest == null || bot.position.computeLongestDistance(position) <
                    bot.position.computeLongestDistance(nearest)) nearest = position
            }
            for (seller in shop.npcSellers) {
                val area = seller.area()
                if (area != null) {
                    consider(area.centerPosition)
                    continue
                }
                for (npc in bot.world.npcs.byCurrentNpcIds(setOf(seller.id()))) {
                    if (npc.isAlive) consider(npc.position)
                }
            }
            return nearest
        }

        /**
         * @return The food that counts the shop has at least [stock] of, at a price the bot pays, the best healing for
         * the coin first.
         */
        private fun offers(bot: Bot, shop: Shop, ids: Set<Int>, coins: Long, stock: Int = 1): List<Offer> =
            shop.items.asSequence().filterNotNull()
                .filter { !it.isDynamic && it.amount >= stock && it.id in ids }
                .mapNotNull { item ->
                    val price = shop.computeBuyValue(item.id, 1).orElse(-1)
                    if (price < 1 || price > coins || price > ceiling(bot, item.id)) null
                    else Offer(item.id, price, Food.ID_TO_FOOD.getValue(item.id).heal * BotFood.bites(item.id),
                               item.amount)
                }
                .sortedBy { it.price.toDouble() / it.healing }.toList()

        /**
         * @return The native price of the stock that can fill [needed] bites, buying the best value offers first.
         */
        private fun cost(shop: Shop, offers: List<Offer>, needed: Int): Long {
            var bites = 0
            var coins = 0L
            for (offer in offers) {
                if (bites >= needed) break
                val each = BotFood.bites(offer.id)
                val pieces = minOf(offer.stock, (needed - bites + each - 1) / each)
                val price = shop.computeBuyValue(offer.id, pieces).orElse(-1)
                if (price < 1) continue
                coins += price
                bites += pieces * each
            }
            return coins
        }

        /**
         * @return The most the bot pays for one: the market's food ceiling, and at most [PRICE_FACTOR] times the guide
         * price.
         */
        private fun ceiling(bot: Bot, id: Int): Long {
            val guide = bot.world.economy.getPrice(id)
            val shop = if (guide < 1L) Long.MAX_VALUE else guide * PRICE_FACTOR
            return minOf(shop, BotFoodDemand.priceCeiling(bot, id))
        }
    }

    private val target = BotFood.count(bot) + needed

    override suspend fun run(): Boolean {
        val missing = target - BotFood.count(bot)
        if (missing < 1 || OwnedRestock.food(bot, missing)) return true
        buy(bot, handler, missing, { !isPaused() && !isTerminated() && bot.scriptStack.current() === this }, bulk)
        return true
    }
}
