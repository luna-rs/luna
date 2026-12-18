package api.bot.action.trading

import api.bot.script.ProductionPlan
import api.bot.action.BotActionHandler
import api.bot.script.BotScript.ActionSafety
import api.predef.ext.get
import api.predef.world
import io.luna.game.model.EntityState
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * Shares shop-sale retention, NPC visits and verified transactions between ordinary sales and bank maintenance.
 * Equipment and supply retention is refreshed per batch; new supply and explicit wanted targets are rechecked per click.
 *
 * @author lare96
 */
class BotStoreSales(private val bot: Bot, private val handler: BotActionHandler) {

    companion object {
        internal const val MINIMUM_GUIDE_PERCENT = 75

        internal fun meetsGuideFloor(proceeds: Int, guide: Long, quantity: Int, percent: Int): Boolean =
            proceeds > 0 && guide > 0 && quantity > 0 && percent in 1..100 &&
                guide <= proceeds.toLong() * 100 / quantity / percent

        /**
         * Zero spendable coins make an ordinary bot desperate. A funded bot must receive a fair payout.
         */
        @JvmStatic
        fun isDesperate(bot: Bot): Boolean {
            if (bot.inventory.computeNonDynamicAmountForId(995) > 0 ||
                bot.bank.computeNonDynamicAmountForId(995) > 0) return false
            return true
        }

        /**
         * Checks the actual GP paid for the quantity. A broke bot may sacrifice one item to recover cash,
         * then must re-evaluate its funding and the spread before selling again.
         */
        internal fun acceptablePayout(proceeds: Int, guide: Long, quantity: Int,
                                      dumb: Boolean, desperate: Boolean): Boolean =
            proceeds > 0 && quantity > 0 &&
                (meetsGuideFloor(proceeds, guide, quantity, MINIMUM_GUIDE_PERCENT) || dumb ||
                    desperate && quantity == 1)

        @JvmStatic
        fun acceptsPayout(bot: Bot, id: Int, quantity: Int, proceeds: Int): Boolean {
            val base = ItemDefinition.ALL.retrieve(id).unnotedId.orElse(id)
            return acceptablePayout(proceeds, bot.world.economy.getPrice(base), quantity,
                bot.personality.isDumb, isDesperate(bot))
        }

        /**
         * Picks the largest native sale batch whose current payout meets the account's spread policy.
         */
        internal fun saleQuantity(available: Int, guide: Long, dumb: Boolean, desperate: Boolean,
                                  quote: (Int) -> Int): Int {
            if (available < 1) return 0
            return listOf(minOf(available, 100), minOf(available, 10), minOf(available, 5), 1).distinct()
                .firstOrNull { acceptablePayout(quote(it), guide, it, dumb, desperate) } ?: 0
        }

        /**
         * Preserves active per-bot requests without turning catalogue targets into bank reservations.
         */
        fun retainedStock(bot: Bot, consumingOwner: Any? = null, consumingPlan: ProductionPlan? = null): Map<Int, Int> {
            val retained = BotTradeIntentions.retainedStock(bot, consumingOwner, consumingPlan).toMutableMap()
            for (wanted in bot.preferences.dynamicWantedItems) {
                if (BotReusableItems.isReusable(wanted.id())) continue
                val id = wanted.id()
                retained[id] = maxOf(retained[id] ?: 0, wanted.min(), wanted.target())
            }
            return retained
        }
    }

    private var retained = emptyMap<Int, Int>()

    /**
     * Rebuilds account-wide equipment and supply retention before starting a new withdrawal batch.
     */
    fun refreshRetention() {
        retained = retainedStock(bot)
    }

    /**
     * Prefers bank notes when a shop accepts them, otherwise keeps the ordinary item form.
     */
    fun saleId(id: Int, fairOnly: Boolean = false): Int {
        val definition = ItemDefinition.ALL.retrieve(id)
        if (definition.isStackable) return id
        val noted = definition.notedId.orElse(id)
        if (noted == id) return id
        if (hasValuableShop(noted, 1, fairOnly = true)) return noted
        if (fairOnly || hasValuableShop(id, 1, fairOnly = true)) return id
        return if (bestUnitPayout(noted) >= bestUnitPayout(id) && hasValuableShop(noted, 1)) noted else id
    }

    internal fun bestUnitPayout(id: Int): Int = shopsFor(id)
        .filter { handler.shop.shopDistance(it) != null }
        .maxOfOrNull { it.quoteSale(id, 1) } ?: 0

    /**
     * Counts actual transferable surplus using the current batch's equipment and the latest supply reservations.
     */
    fun sellableAmount(id: Int): Int {
        if (bot.preferences.isMerchant) return 0
        val wanted = bot.preferences.getDynamicWantedItem(id)
        val explicit = if (BotReusableItems.isReusable(id)) BotTradeIntentions.reusableReserve(bot, id)
            else if (wanted != null) maxOf(wanted.min(), wanted.target(), 0) else 0
        val reserve = maxOf(retained[id] ?: 0, BotTradeIntentions.saleSupplyTarget(bot, id), explicit)
        return BotTradeManager.saleableAmount(bot, id, emptyList(), mapOf(id to reserve))
    }

    /**
     * Finds accepting GP shops with current stock capacity. General stores receive notes for noteable items.
     * Native selling remains authoritative after suspension.
     */
    fun shopsFor(id: Int): List<Shop> = world.shops.values().filter {
        it.currency == Currency.COINS && it.npcSellers.isNotEmpty() && it.computeCanSell(id) &&
            (it.buyPolicy != BuyPolicy.ALL || ItemDefinition.ALL.retrieve(id).isStackable ||
                ItemDefinition.ALL.retrieve(id).notedId.isEmpty) &&
            it.quoteSale(id, 1) > 0
    }

    /**
     * Ranks specialists by current batch payout per estimated travel time. General stores come last.
     */
    fun rankedShops(id: Int, amount: Int, fairOnly: Boolean = false): List<Shop> {
        val emergency = !fairOnly && !bot.personality.isDumb && isDesperate(bot)
        return shopsFor(id).mapNotNull { shop ->
            val payout = quotedPayout(shop, id, amount, fairOnly)
            if (payout == 0) return@mapNotNull null
            val distance = handler.shop.shopDistance(shop) ?: return@mapNotNull null
            shop to if (emergency) shop.quoteSale(id, 1).toDouble() else payout.toDouble() / (25 + distance)
        }.sortedWith(compareBy<Pair<Shop, Double>> { !emergency && it.first.isGeneralStore }
            .thenByDescending { it.second }.thenBy { it.first.name }).map { it.first }
    }

    internal fun hasValuableShop(id: Int, amount: Int, fairOnly: Boolean = false): Boolean =
        shopsFor(id).any { quotedPayout(it, id, amount, fairOnly) > 0 && handler.shop.shopDistance(it) != null }

    private fun quotedPayout(shop: Shop, id: Int, amount: Int, fairOnly: Boolean): Int {
        val quantity = quotedQuantity(shop, id, amount, fairOnly)
        return if (quantity > 0) shop.quoteSale(id, quantity) else 0
    }

    private fun quotedQuantity(shop: Shop, id: Int, amount: Int, fairOnly: Boolean): Int {
        val base = ItemDefinition.ALL.retrieve(id).unnotedId.orElse(id)
        val guide = bot.world.economy.getPrice(base)
        return saleQuantity(amount, guide, !fairOnly && bot.personality.isDumb,
            !fairOnly && isDesperate(bot)) { shop.quoteSale(id, it) }
    }

    /**
     * Travels to a shopkeeper and opens the shop through its native interaction.
     */
    suspend fun openShop(shop: Shop, canContinue: () -> Boolean): Boolean =
        handler.shop.travelToShop(shop) { safe() && canContinue() } != null

    /**
     * Sells a bounded carried quantity through native widget actions, verifying each decrease and currency capacity.
     * The caller may impose stricter retention or session bounds through [canContinue].
     */
    suspend fun sellItem(shop: Shop, id: Int, maxAmount: Int, maximumActions: Int = Int.MAX_VALUE,
                         canContinue: () -> Boolean = { true }, beforeAction: () -> Unit = {},
                         fairOnly: Boolean = false, afterSale: (Int) -> Unit = {}): Int {
        var sold = 0
        var actions = 0
        while (safe() && canContinue() && actions < maximumActions &&
            bot.overlays[ShopInterface::class]?.shop === shop &&
            shop.quoteSale(id, 1) > 0) {
            if (bot.inventory.any { it != null && it.id == id && it.isDynamic }) break
            val baseId = ItemDefinition.ALL.retrieve(id).unnotedId.orElse(id)
            val held = bot.inventory.computeAmountForId(id)
            val available = minOf(maxAmount - sold, sellableAmount(baseId), held)
            if (available < 1 || !bot.inventory.hasSpaceFor(Item(995))) break
            val quantity = quotedQuantity(shop, id, available, fairOnly)
            if (quantity == 0) break
            val before = bot.inventory.computeAmountForId(id)
            actions++
            beforeAction()
            val success = shop.sell(bot, bot.inventory.computeIndexForId(id), quantity)
            val decrease = before - bot.inventory.computeAmountForId(id)
            if (!success || decrease < 1) break
            sold += decrease
            afterSale(decrease)
            if (!safe()) break
            delay(600.milliseconds)
        }
        return sold
    }

    private fun safe(): Boolean = !bot.preferences.isMerchant && bot.state == EntityState.ACTIVE &&
        ActionSafety.NON_COMBAT.allows(bot)
}
