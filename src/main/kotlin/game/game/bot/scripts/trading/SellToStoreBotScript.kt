
package game.bot.scripts.trading

import api.bot.script.DynamicBotScript
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotStoreSales
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePrice
import api.bot.action.trading.BotTradePurpose
import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Sells actual surplus by visiting registered GP shops.
 *
 * Active supplies, personal cosmetic copies and useful equipment share marketplace retention rules. Broad default
 * wanted targets do not prevent gathered loot from being sold. Merchants never use this script. A trip starts only
 * when actual transferable surplus has an accepting GP shop at an acceptable payout.
 * A funded buyer is preferred before a fallback shop visit; dumb or broke bots may accept poorer payouts.
 *
 * Items are banked and withdrawn in batches, leaving room for proceeds. Each batch refreshes equipment retention;
 * each sale checks current ownership and newly recorded supply requirements. Equipped and dynamic items are protected.
 *
 * Shop currency and selling policies remain authoritative. Shops that
 * cannot be opened or stop accepting an item are skipped for the remainder of that item's sale.
 *
 * This is a dynamic script because the shopping trip has no state that must survive logout or restart.
 *
 * @param bot The bot performing the selling activity.
 * @param targetId Optional single commodity from a targeted marketplace sale.
 * @author lare96
 */
class SellToStoreBotScript(bot: Bot, private val targetId: Int? = null,
                           private val afterMarketAttempt: Boolean = false,
                           duration: Duration = 20.minutes) : DynamicBotScript(bot) {

    private val sales = BotStoreSales(bot, handler)
    private val deadline = System.currentTimeMillis() + duration.inWholeMilliseconds
    private var startedTrip = false
    internal var soldUnits = 0L
        private set

    override suspend fun run(): Boolean {
        val remainingTime = deadline - System.currentTimeMillis()
        if (remainingTime > 0) withTimeoutOrNull(remainingTime) { liquidate() }
        return true
    }

    private suspend fun liquidate(): Boolean {
        val surplus = saleCandidates()
        if (surplus.isEmpty()) return true
        startedTrip = true
        sales.refreshRetention()
        for (item in surplus) {
            val id = item.id
            var remaining = item.amount
            val failedShops = HashSet<Shop>()

            while (remaining > 0 && canUseStore()) {
                if (sales.rankedShops(sales.saleId(id), remaining).none { it !in failedShops }) {
                    break
                }
                val available = minOf(remaining, sellableAmount(id))
                if (available < 1) {
                    break
                }

                // Banking normalizes noted inventory items and leaves a free slot for sale proceeds.
                if (!handler.banking.travelToBankDepositAll()) {
                    bot.log("Could not prepare inventory for selling.")
                    return true
                }
                if (!canUseStore()) return true
                sales.refreshRetention()
                val saleId = sales.saleId(id)
                handler.banking.clickBankingMode(saleId != id)
                // Withdrawal selects by id and cannot safely choose a normal item from mixed dynamic stock.
                if (bot.bank.any { it != null && it.id == id && it.isDynamic }) break
                val capacity = if (itemDef(saleId).isStackable) Int.MAX_VALUE else
                    (bot.inventory.computeRemainingSize() - 1).coerceAtLeast(0)
                val amount = minOf(available, sellableAmount(id), bot.bank.computeAmountForId(id), capacity)
                if (amount < 1 || !handler.banking.withdraw(Item(id, amount))) {
                    break
                }
                if (!canUseStore()) return true

                val before = bot.inventory.computeAmountForId(saleId)
                for (shop in sales.rankedShops(saleId, minOf(remaining, before))
                    .filterNot { it in failedShops }) {
                    if (!sales.openShop(shop, ::canUseStore)) {
                        failedShops += shop
                        continue
                    }
                    val sold = sellItem(shop, saleId, remaining)
                    remaining -= sold
                    soldUnits += sold
                    if (bot.inventory.computeAmountForId(saleId) < 1 || remaining < 1 || sellableAmount(id) < 1) {
                        break
                    }
                    // This shop stopped accepting the item; try another instead of repeating failed clicks.
                    failedShops += shop
                }
                if (bot.inventory.computeAmountForId(saleId) >= before) {
                    break
                }
            }
        }
        return true
    }

    /**
     * Shares actual marketplace surplus and prices while excluding stock without an accessible shop buyer.
     */
    internal fun saleCandidates(): List<Item> {
        if (!canUseStore()) return emptyList()
        sales.refreshRetention()
        return BotTradeManager.computeOfferItems(bot, BotTradePrice.EXACT, BotTradePurpose.SELL)
            .sortedByDescending { it.totalPrice() }.mapNotNull { quote ->
                val id = quote.item.id
                val amount = minOf(quote.item.amount, sellableAmount(id))
                if ((targetId == null || id == targetId) && amount > 0 &&
                    sales.hasValuableShop(sales.saleId(id), amount)) Item(id, amount) else null
            }
    }

    /**
     * Rechecks trading space before preparing a shop trip and after travel or banking may have freed a market spot.
     */
    private fun canUseStore(): Boolean = System.currentTimeMillis() < deadline && !bot.preferences.isMerchant &&
        (startedTrip || afterMarketAttempt || bot.personality.isDumb || BotStoreSales.isDesperate(bot) ||
            BotMarketplace.entries.none { it.hasAvailableTradingSpot(bot) })

    /**
     * Computes the quantity of an item that can be sold without violating its retention target.
     *
     * Uses this banking batch's equipment retention and any newly recorded supply target. Ownership and
     * non-dynamic transferable quantities are checked again after every suspension without rescanning all gear.
     *
     * @param id The item id to check.
     * @return The surplus quantity available for sale, clamped between zero and [Int.MAX_VALUE].
     */
    internal fun sellableAmount(id: Int): Int {
        return sales.sellableAmount(id)
    }

    /**
     * Sells an item to the specified shop without exceeding the permitted sale quantity.
     *
     * Continues while the bot is still at the open shop and the shop accepts the item.
     * Each transaction rechecks the current inventory
     * quantity and retained stock before choosing a Sell-100 action or a smaller action for restricted quantities.
     *
     * Successful sales are counted using the actual inventory decrease. Processing stops when
     * an action fails, makes no progress, or the shop is no longer eligible.
     *
     * @param shop The shop receiving the items.
     * @param id The item id being sold.
     * @param maxAmount The maximum quantity this invocation may sell.
     * @return The total quantity successfully sold during this invocation.
     */
    private suspend fun sellItem(shop: Shop, id: Int, maxAmount: Int): Int {
        return sales.sellItem(shop, id, maxAmount, canContinue = { canUseStore() })
    }

    override suspend fun finish() {
        if (startedTrip) bot.overlays.closeWindows()
    }
}
