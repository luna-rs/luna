package api.bot.action

import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.walk.WebWalker
import engine.controllers.WildernessLocatableController
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
import kotlin.coroutines.cancellation.CancellationException

/**
 * Plans a bounded visit to a live seller of a tool the bot can use and pay for.
 *
 * @author lare96
 */
internal class BotToolShops(private val bot: Bot, private val handler: BotActionHandler, private val visits: BotShopVisits) {
    companion object {
        private const val MAX_WALK_COST = 180.0
        private const val MILLIS_PER_WALK_COST = 1_200.0
        private const val PURCHASE_RESERVE_MILLIS = 10_000L
        private val COINS = Currency.COINS.id
    }

    /**
     * A live seller, the highest acceptable tier they stock, and its current native price.
     *
     * @author lare96
     */
    class Visit(val id: Int, val rank: Int, val shop: Shop, val seller: Npc, val price: Long) {
        fun safe(): Boolean = !WildernessLocatableController.inside(seller.position)
    }

    suspend fun choose(ordered: List<Int>, coins: Int, deadline: Long): Visit? {
        if (coins < 1 || !ActionSafety.NON_COMBAT.await(bot)) return null
        val offers = offers(ordered, coins)
        if (offers.isEmpty()) return null
        val first = plan(offers, deadline)
        if (first != null && ready(first)) return first
        val bankFor = first ?: offers.firstOrNull { !ready(it) } ?: return null
        // The bank can change both the reachable shops and the capabilities available to the web walker.
        if (deadline - System.currentTimeMillis() <= PURCHASE_RESERVE_MILLIS || !stage(bankFor, coins)) return null
        return plan(offers(ordered, coins).filter(::ready), deadline)
    }

    private fun offers(ordered: List<Int>, coins: Int): List<Visit> {
        val shops = HashSet<Shop>()
        return buildList {
            for ((rank, id) in ordered.withIndex()) {
                for (quote in BotSupplySources.visits(bot, id, 1)) {
                    val shop = quote.shop ?: continue
                    if (quote.unitPrice !in 1..coins.toLong() || !shops.add(shop)) continue
                    for (seller in visits.sellers(shop)) {
                        val offer = Visit(id, rank, shop, seller, quote.unitPrice)
                        if (offer.safe()) add(offer)
                    }
                }
            }
        }
    }

    private suspend fun plan(offers: List<Visit>, deadline: Long): Visit? {
        if (deadline - System.currentTimeMillis() <= PURCHASE_RESERVE_MILLIS) return null
        val origin = bot.position
        val planned = offers.map { it to WebWalker.planAsync(bot, it.seller.position) }
        val costs = planned.mapNotNull { (visit, plan) ->
            try {
                plan.await()?.cost?.let { visit to it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        if (bot.position != origin || !ActionSafety.NON_COMBAT.allows(bot)) return null
        val maximum = minOf(MAX_WALK_COST, (deadline - System.currentTimeMillis() - PURCHASE_RESERVE_MILLIS) /
            MILLIS_PER_WALK_COST)
        return costs.asSequence().filter { (visit, cost) -> visit.safe() && cost <= maximum }
            .minWithOrNull(compareBy<Pair<Visit, Double>> { it.first.rank }.thenBy { it.second })?.first
    }

    private fun ready(visit: Visit): Boolean =
        bot.inventory.computeAmountForId(COINS) >= visit.price &&
            bot.inventory.hasSpaceFor(Item(visit.shop.stockIdFor(visit.id)))

    private suspend fun stage(visit: Visit, coins: Int): Boolean {
        if (!handler.banking.travelToBankOpen() || !ActionSafety.NON_COMBAT.await(bot)) return false
        handler.banking.clickBankingMode(false)
        val tool = Item(visit.shop.stockIdFor(visit.id))
        if (!bot.inventory.hasSpaceForAll(listOf(tool, Item(COINS))) &&
            !handler.banking.depositInventory(setOf(visit.id, COINS))) return false
        val held = bot.inventory.computeAmountForId(COINS)
        val wallet = minOf(coins.toLong(), held.toLong() + bot.bank.computeAmountForId(COINS))
        val missing = (wallet - held).coerceAtLeast(0L).toInt()
        return missing == 0 || handler.banking.withdraw(Item(COINS, missing))
    }
}
