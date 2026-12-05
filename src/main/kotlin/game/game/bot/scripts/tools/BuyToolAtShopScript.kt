package game.bot.scripts.tools

import api.bot.action.BotSupplyPurchase
import api.bot.action.BotSupplySources
import api.bot.action.tools.BotTools
import api.bot.action.trading.BotGearDemand
import api.bot.script.DynamicBotScript
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.WebWalker
import engine.controllers.WildernessLocatableController
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotTools.Way.TOOL_SHOP] session: buys [tool] at a shop.
 *
 * Of the nearest shops that stock the tool at a price the bot pays, the one with the cheapest walk is used if that
 * walk is within [walk], as the walker's trip cost: a longer errand than the setup of a gathering session, since the
 * bot already works. Shops in the Wilderness are left out. The shop is chosen once: a fight or an event that pauses
 * the trip does not change it, and the walk limit applies only to that first choice. A bot carrying too few coins
 * takes them from its bank first. The long walk is the walker's, under this script's own time limit, and opening the
 * shop only has the last tiles left. It buys one and remembers what it paid.
 *
 * @author TheLining
 */
class BuyToolAtShopScript(bot: Bot, private val tool: Int, private val walk: Double) : DynamicBotScript(bot) {

    companion object {

        /**
         * How long the bank, the walk and the buy may take together, from the first run.
         */
        private val VISIT = 12.minutes

        /**
         * How many of the nearest shops have their walk planned.
         */
        private const val NEAREST = 4

        /**
         * How close to the seller the long walk ends, in tiles. The shop's own approach does the rest.
         */
        private const val SELLER_RADIUS = 6

        /**
         * A shop that stocks the tool, and the seller nearest the bot.
         */
        private class Stall(val shop: Shop, val seller: Position, val price: Long)

        /**
         * @return Where the shop's seller nearest the bot stands, or `null` if none is in the world.
         */
        fun seller(bot: Bot, shop: Shop): Position? {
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
         * @return The shops that stock [tool] at a price the bot pays, nearest first, outside the Wilderness and within a
         * straight line that [walk] can cover.
         */
        private fun stalls(bot: Bot, tool: Int, walk: Double): List<Stall> {
            val coins = BotGearDemand.allowance(bot).toLong()
            return BotSupplySources.visits(bot, tool, 1).asSequence()
                .filter { it.shop != null && it.unitPrice in 1L..coins }
                .mapNotNull { quote ->
                    val shop = quote.shop!!
                    val seller = seller(bot, shop) ?: return@mapNotNull null
                    if (WildernessLocatableController.inside(seller)) return@mapNotNull null
                    Stall(shop, seller, quote.unitPrice).takeIf { BotTools.distance(bot.position, seller) <= walk }
                }
                .sortedBy { BotTools.distance(bot.position, it.seller) }.take(NEAREST).toList()
        }
    }

    /**
     * The shop chosen at the first plan, kept while the trip is paused and resumed.
     */
    private var chosen: Stall? = null

    /**
     * When the visit runs out, in real time, set at the first run.
     */
    private var deadline = 0L

    override suspend fun run(): Boolean {
        if (deadline == 0L) deadline = System.currentTimeMillis() + VISIT.inWholeMilliseconds
        val left = deadline - System.currentTimeMillis()
        val bought = if (left > 0L) withTimeoutOrNull(left.milliseconds) { visit() } else null
        if (bought == true) {
            BotTools.concluded(bot)
            return true
        }
        // A fight or an event that paused the trip does not end the errand; it runs again once the bot is back.
        if (isTerminated()) return true
        if (isPaused()) return false
        BotTools.concluded(bot)
        return true
    }

    private suspend fun visit(): Boolean {
        val purchase = BotSupplyPurchase(bot, handler)
        fun safe() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this && purchase.safe()
        if (!safe()) return false
        var stall = chosen ?: choose() ?: return false
        chosen = stall
        val carried = bot.inventory.computeAmountForId(Currency.COINS.id).toLong()
        if (carried < stall.price || bot.inventory.computeRemainingSize() < 1) {
            if (!handler.banking.travelToBankOpen() || !safe()) return false
            handler.banking.clickBankingMode(false)
            if (!handler.banking.depositInventory(setOf(Currency.COINS.id)) || !safe()) return false
            val missing = minOf(stall.price - bot.inventory.computeAmountForId(Currency.COINS.id),
                bot.bank.computeAmountForId(Currency.COINS.id).toLong())
            if ((missing > 0 && !handler.banking.withdraw(Item(Currency.COINS.id, missing.toInt()))) || !safe()) {
                return false
            }
            // The bank detour changes the available routes and the buyer's position.
            bot.overlays.closeWindows()
            stall = choose() ?: return false
            chosen = stall
        }
        val shop = stall.shop
        // Opening a shop gives its walk at most four minutes, so the long part of the trip is walked first.
        if (!safe() || !handler.webWalkTo(stall.seller, SELLER_RADIUS, 2, BankAccess.NONE, false)) return false
        if (handler.shop.travelToShop(shop, ::safe) == null) {
            if (safe()) bot.log("Tools: could not open ${shop.name}.")
            return false
        }
        var got = false
        try {
            if (safe() && handler.shop.canTradeWith(shop)) {
                val price = shop.computeBuyValue(tool, 1).orElse(-1)
                val coins = bot.inventory.computeAmountForId(Currency.COINS.id)
                if (price in 1..coins && price <= BotGearDemand.allowance(bot)) {
                    val before = bot.inventory.computeAmountForId(tool)
                    handler.shop.buyUpTo(shop, tool, 1, coins)
                    val spent = (coins - bot.inventory.computeAmountForId(Currency.COINS.id)).coerceAtLeast(0)
                    got = bot.inventory.computeAmountForId(tool) > before
                    if (got && spent > 0) bot.memory.knowHow.traded(tool, spent.toLong(), true)
                }
            }
        } finally {
            bot.overlays.closeWindows()
        }
        bot.log("Tools: ${if (got) "bought" else "could not buy"} ${BotTools.name(tool)} at ${shop.name}.")
        return got
    }

    /**
     * @return The shop with the cheapest walk within [walk], or `null` if there is none.
     */
    private suspend fun choose(): Stall? {
        val safe = BotSupplyPurchase(bot, handler)::safe
        val best = stalls(bot, tool, walk).mapNotNull { stall ->
            val cost = try {
                WebWalker.planAsync(bot, stall.seller).await()?.cost
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            cost?.takeIf { it <= walk }?.let { stall to it }
        }.minByOrNull { it.second }?.first
        if (best == null && safe()) bot.log("Tools: no shop with ${BotTools.name(tool)} within a trip.")
        return best
    }
}
