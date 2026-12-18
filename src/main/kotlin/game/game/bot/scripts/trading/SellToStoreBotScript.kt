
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
import io.luna.game.model.mob.varp.PersistentVarp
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
    private var previousBankMode: Int? = null
    internal var soldUnits = 0L
        private set

    override suspend fun run(): Boolean {
        val remainingTime = deadline - System.currentTimeMillis()
        if (remainingTime > 0) withTimeoutOrNull(remainingTime) { liquidate() }
        return true
    }

    private suspend fun liquidate() {
        val fair = saleCandidates(fairOnly = true)
        if (fair.isEmpty() && !bot.personality.isDumb && !BotStoreSales.isDesperate(bot)) return
        startedTrip = true
        if (!liquidatePass(fairOnly = true, surplus = fair)) return
        if (bot.personality.isDumb || BotStoreSales.isDesperate(bot)) liquidatePass(fairOnly = false)
    }

    private suspend fun liquidatePass(fairOnly: Boolean, surplus: List<Item> = saleCandidates(fairOnly)): Boolean {
        if (surplus.isEmpty()) return true
        for (item in surplus) {
            val id = item.id
            var remaining = item.amount
            val failedShops = HashSet<Shop>()

            while (remaining > 0 && canUseStore()) {
                if (sales.rankedShops(sales.saleId(id, fairOnly), remaining, fairOnly).none { it !in failedShops }) {
                    break
                }
                val available = minOf(remaining, sellableAmount(id))
                if (available < 1) {
                    break
                }

                // Banking normalizes noted inventory items and leaves a free slot for sale proceeds.
                if (!handler.banking.travelToBankDepositAll()) {
                    bot.log("Could not prepare inventory for selling.")
                    return false
                }
                if (!canUseStore()) return false
                sales.refreshRetention()
                val saleId = sales.saleId(id, fairOnly)
                if (previousBankMode == null) previousBankMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
                handler.banking.clickBankingMode(saleId != id)
                // Withdrawal selects by id and cannot safely choose a normal item from mixed dynamic stock.
                if (bot.bank.any { it != null && it.id == id && it.isDynamic }) break
                val capacity = if (itemDef(saleId).isStackable) Int.MAX_VALUE else
                    (bot.inventory.computeRemainingSize() - 1).coerceAtLeast(0)
                val amount = minOf(available, sellableAmount(id), bot.bank.computeAmountForId(id), capacity)
                if (amount < 1 || !handler.banking.withdraw(Item(id, amount))) {
                    break
                }
                if (!canUseStore()) return false

                val before = bot.inventory.computeAmountForId(saleId)
                for (shop in sales.rankedShops(saleId, minOf(remaining, before), fairOnly)
                    .filterNot { it in failedShops }) {
                    if (!sales.openShop(shop, ::canUseStore)) {
                        failedShops += shop
                        continue
                    }
                    sales.refreshRetention()
                    val sold = sales.sellItem(shop, saleId, remaining, canContinue = ::canUseStore,
                        fairOnly = fairOnly, afterSale = { soldUnits += it })
                    remaining -= sold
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
    internal fun saleCandidates(): List<Item> =
        saleCandidates(fairOnly = true).ifEmpty {
            if (bot.personality.isDumb || BotStoreSales.isDesperate(bot)) saleCandidates(fairOnly = false)
            else emptyList()
        }

    private fun saleCandidates(fairOnly: Boolean): List<Item> {
        if (!canUseStore()) return emptyList()
        sales.refreshRetention()
        val candidates = BotTradeManager.computeOfferItems(bot, BotTradePrice.EXACT, BotTradePurpose.SELL)
            .sortedByDescending { it.totalPrice() }.mapNotNull { quote ->
                val id = quote.item.id
                val amount = minOf(quote.item.amount, sellableAmount(id))
                if ((targetId == null || id == targetId) && amount > 0 &&
                    sales.hasValuableShop(sales.saleId(id, fairOnly), amount, fairOnly)) Item(id, amount) else null
            }
        // Cash emergencies should sacrifice the smallest possible amount of value.
        return if (!fairOnly && !bot.personality.isDumb) candidates.sortedBy {
            (bot.world.economy.getPrice(it.id) - sales.bestUnitPayout(sales.saleId(it.id))).coerceAtLeast(0L)
        } else candidates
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

    override suspend fun finish() {
        if (startedTrip) bot.overlays.closeWindows()
        previousBankMode?.let { bot.varpManager.setValue(PersistentVarp.WITHDRAW_AS_NOTE, it) }
        previousBankMode = null
    }
}
