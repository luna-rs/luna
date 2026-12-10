package api.bot.action.trading

import api.bot.script.ProductionPlan
import api.bot.action.BotActionHandler
import api.bot.script.BotScript.ActionSafety
import api.predef.ext.get
import api.predef.ext.totalItemAmount
import api.predef.world
import io.luna.game.model.EntityState
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WantedItemDefinition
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
        internal fun meetsGuideFloor(proceeds: Int, guide: Long, quantity: Int, percent: Int): Boolean =
            proceeds > 0 && proceeds.toLong() * 100 >= guide * quantity * percent

        /**
         * Preserves custom wanted quantities without treating the shared default catalogue as a bank reservation.
         * Wanted-item equality compares ids only, so every persisted setting is compared explicitly.
         */
        fun retainedStock(bot: Bot, consumingOwner: Any? = null, consumingPlan: ProductionPlan? = null): Map<Int, Int> {
            val retained = BotTradeIntentions.retainedStock(bot, consumingOwner, consumingPlan).toMutableMap()
            for (wanted in bot.preferences.wantedItems) {
                if (BotReusableItems.isReusable(wanted.id())) continue
                val default = WantedItemDefinition.DEFAULT.get(wanted.id()).orElse(null)
                if (default == null || wanted.min() != default.min() || wanted.target() != default.target() ||
                    wanted.skill() != default.skill() || wanted.maxLevel() != default.maxLevel() ||
                    wanted.priority() != default.priority() || wanted.tags() != default.tags()) {
                    val id = ItemDefinition.ALL.get(wanted.id()).map { it.unnotedId.orElse(wanted.id()) }
                        .orElse(wanted.id())
                    retained[id] = maxOf(retained[id] ?: 0, wanted.min().coerceAtLeast(0), wanted.target().coerceAtLeast(0))
                }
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
    fun saleId(id: Int): Int {
        val definition = ItemDefinition.ALL.retrieve(id)
        if (definition.isStackable) return id
        val noted = definition.notedId.orElse(id)
        return if (noted != id && shopsFor(noted).isNotEmpty()) noted else id
    }

    /**
     * Counts actual transferable surplus using the current batch's equipment and the latest supply reservations.
     */
    fun sellableAmount(id: Int): Int {
        if (bot.preferences.isMerchant) return 0
        val wanted = bot.preferences.getWantedItem(id)
        val default = WantedItemDefinition.DEFAULT.get(id).orElse(null)
        val explicit = if (BotReusableItems.isReusable(id)) BotTradeIntentions.reusableReserve(bot, id)
            else if (wanted != null && (default == null || wanted.min() != default.min() ||
                wanted.target() != default.target() || wanted.skill() != default.skill() ||
                wanted.maxLevel() != default.maxLevel() || wanted.priority() != default.priority() ||
                wanted.tags() != default.tags())) maxOf(wanted.min(), wanted.target(), 0) else 0
        val reserve = maxOf(retained[id] ?: 0, BotTradeIntentions.saleSupplyTarget(bot, id), explicit)
        val transferable = (bot.inventory.filterNotNull() + bot.bank.filterNotNull()).asSequence()
            .filter { !it.isDynamic && it.itemDef.unnotedId.orElse(it.id) == id }
            .sumOf { it.amount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return minOf(transferable,
            (bot.totalItemAmount(id).toLong() - reserve).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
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
    fun rankedShops(id: Int, amount: Int, minimumGuidePercent: Int): List<Shop> {
        return shopsFor(id).mapNotNull { shop ->
            val payout = quotedPayout(shop, id, amount, minimumGuidePercent)
            if (payout == 0) return@mapNotNull null
            val distance = handler.shop.shopDistance(shop) ?: return@mapNotNull null
            shop to payout.toDouble() / (25 + distance)
        }.sortedWith(compareBy<Pair<Shop, Double>> { it.first.isGeneralStore }
            .thenByDescending { it.second }.thenBy { it.first.name }).map { it.first }
    }

    internal fun hasValuableShop(id: Int, amount: Int, minimumGuidePercent: Int): Boolean =
        shopsFor(id).any { quotedPayout(it, id, amount, minimumGuidePercent) > 0 }

    private fun quotedPayout(shop: Shop, id: Int, amount: Int, minimumGuidePercent: Int): Int {
        if (amount < 1) return 0
        val base = ItemDefinition.ALL.retrieve(id).unnotedId.orElse(id)
        val guide = bot.world.economy.getPrice(base)
        val batch = minOf(amount, 100)
        for (quantity in listOf(batch, minOf(batch, 10), minOf(batch, 5), 1).distinct()) {
            val payout = shop.quoteSale(id, quantity)
            if (meetsGuideFloor(payout, guide, quantity, minimumGuidePercent)) return payout
        }
        return 0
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
                         minimumGuidePercent: Int = 0): Int {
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
            val before = bot.inventory.computeAmountForId(id)
            actions++
            beforeAction()
            val success = if (minimumGuidePercent > 0) {
                val guide = bot.world.economy.getPrice(baseId)
                val quantity = listOf(minOf(100, held), 10, 5, 1).firstOrNull {
                    it <= available && meetsGuideFloor(shop.quoteSale(id, it), guide, it, minimumGuidePercent)
                } ?: break
                shop.sell(bot, bot.inventory.computeIndexForId(id), quantity)
            } else when {
                available >= minOf(100, held) -> handler.shop.sell100(id).await()
                available >= 10 -> handler.shop.sell10(id).await()
                available >= 5 -> handler.shop.sell5(id).await()
                else -> handler.shop.sell1(id).await()
            }
            if (!safe()) break
            val decrease = before - bot.inventory.computeAmountForId(id)
            if (!success || decrease < 1) break
            sold += decrease
            if (minimumGuidePercent > 0) delay(600.milliseconds)
        }
        return sold
    }

    private fun safe(): Boolean = !bot.preferences.isMerchant && bot.state == EntityState.ACTIVE &&
        ActionSafety.NON_COMBAT.allows(bot)
}
