package api.bot.action

import api.bot.SuspendableCondition
import api.bot.Suspendable.delay
import api.bot.SuspendableFuture
import api.bot.SuspendableFuture.SuspendableFutureFailed
import api.bot.zone.SubZone
import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradePurpose
import api.bot.action.trading.BotFoodDemand
import api.bot.action.trading.BotUtilityPurchases
import api.bot.script.BotScript.ActionSafety
import api.bot.script.BotScript
import api.bot.script.ProductionPlan
import api.bot.webwalk.walk.WebWalker
import engine.controllers.WildernessLocatableController
import game.bot.scripts.ObtainDustyKeyBotScript
import game.bot.scripts.trading.TradeBotScript
import game.obj.doors.BrassKeyDoor
import io.luna.game.model.mob.bot.Bot
import api.predef.*
import api.predef.ext.*
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueue
import io.luna.game.model.mob.dialogue.NpcDialogue
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.PlayerDialogue
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import java.util.WeakHashMap

/**
 * Allows a supply outing to include a bank visit, travel and the native purchase.
 */
internal val SUPPLY_TRIP_TIMEOUT = 5.minutes

/**
 * The longest walk to a shop for one tool, as the walker's trip cost: about three minutes on foot, which leaves the
 * rest of a supply trip for a bank visit and the purchase.
 */
private const val TOOL_TRIP_WALK = 180.0

/**
 * The seconds a slow walk takes for each unit of the walker's trip cost.
 */
private const val SECONDS_PER_WALK_COST = 1.2

/**
 * Leaves time to walk to a seller and use the normal trade interface.
 */
internal val TRADE_TRIP_TIMEOUT = 4.minutes

/**
 * A [BotActionHandler] implementation for shop related actions.
 */
class BotShopActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    private val visits = BotShopVisits(bot, handler)

    /**
     * Opens the expected shop by travelling to and interacting with one of its NPCs.
     */
    suspend fun travelToShop(shop: Shop, canContinue: () -> Boolean = { true }): ShopInterface? =
        visits.open(shop, canContinue)

    /**
     * Verifies that the bot is still visiting this shopkeeper.
     */
    fun canTradeWith(shop: Shop): Boolean = visits.canTradeWith(shop)

    internal fun shopDistance(shop: Shop): Long? = visits.distance(shop)

    /**
     * Tracks the last supply script queued for each item by the owning activity.
     */
    private val supplyAttempts = WeakHashMap<BotScript, MutableMap<Int, SupplyAttempt>>()

    /**
     * Separates a completed trade attempt from the later visit to Velrak.
     *
     * @author lare96
     */
    private enum class SupplyAttempt { TRADE, VELRAK }

    /**
     * One finite GP budget shared by every item in a guarded acquisition basket.
     *
     * @author lare96
     */
    private class PurchaseBudget(var remainingCoins: Int, val maximumUnitPrices: Map<Int, Long>,
                                 val recordSpending: (Int) -> Unit,
                                 val productionLimits: Map<Int, BotTradeIntentions.ProductionPurchaseLimit>,
                                 val foodIdentities: Map<Int, String>, val bankSupplies: Boolean = false,
                                 val shop: Shop? = null)

    /**
     * The one shop visit chosen for a missing tool.
     *
     * @property rank The tool's place in the caller's order of preference, best first.
     * @property seller Where the shop's seller stands.
     */
    private class ToolTrip(val id: Int, val rank: Int, val shop: Shop, val price: Long, val seller: Position)

    /**
     * Executes one price-protected GP purchase on the game thread through the native shop transaction.
     * The expected overlay, access, quantity, space and current quote are checked without suspending before buying.
     * Ordinary queued shop clicks retain their existing behavior; this action is for finite bargain purchases.
     */
    fun buyQuoted(shop: Shop, id: Int, amount: Int, maxTotalCost: Int,
                  expectedProduction: BotTradeIntentions.ProductionPurchaseLimit? = null): Boolean =
        shop.currency == Currency.COINS && buyExact(shop, id, amount, maxTotalCost, expectedProduction)

    /**
     * Buys the largest affordable batch of up to one hundred within the caller's quantity and spending limits.
     * Stock, capacity and the exact price are checked in the same game-thread operation as payment, so restocking
     * cannot turn a partial batch into an oversized purchase. Successful purchases yield before the next batch.
     */
    suspend fun buyUpTo(shop: Shop, id: Int, maxAmount: Int, maxTotalCost: Int,
                        expectedProduction: BotTradeIntentions.ProductionPurchaseLimit? = null,
                        expectedFoodIdentity: String? = null): Boolean {
        val production = BotTradeIntentions.productionLimit(bot, id)
        if (expectedProduction != null && (production == null ||
            production.identity !== expectedProduction.identity || production.expires != expectedProduction.expires)) return false
        if (expectedFoodIdentity != null && (expectedFoodIdentity != BotFoodDemand.identity(bot) ||
                !BotFoodDemand.handles(bot, id) || shop.currency != Currency.COINS)) return false
        val wallet = minOf(maxTotalCost.toLong(), bot.inventory.computeAmountForId(shop.currency.id).toLong(),
            production?.maximumCoins ?: Long.MAX_VALUE,
            if (expectedFoodIdentity == null) Long.MAX_VALUE else BotFoodDemand.allowance(bot).toLong()).toInt()
        if (maxAmount < 1 || wallet < 1) return false
        if (production != null && shop.currency != Currency.COINS) return false
        val stockId = shop.stockIdFor(id)
        val capacity = if (itemDef(stockId).isStackable) Int.MAX_VALUE else bot.inventory.computeRemainingSize()
        var quantity = minOf(100, maxAmount, shop.items.computeAmountForId(stockId), capacity,
            Int.MAX_VALUE - bot.inventory.computeAmountForId(stockId))
        if (production != null) quantity = minOf(quantity,
            (production.target.toLong() - bot.totalItemAmount(id)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        if (expectedFoodIdentity != null) quantity = minOf(quantity, BotFoodDemand.deficit(bot))
        while (quantity > 0) {
            val quote = shop.computeBuyValue(stockId, quantity).orElse(-1)
            if (quote in 1..wallet && bot.inventory.hasSpaceFor(Item(stockId, quantity)) &&
                (production == null || (quote.toLong() + quantity - 1L) / quantity <= production.maximumUnitPrice) &&
                (expectedFoodIdentity == null || (quote.toLong() + quantity - 1L) / quantity <=
                    BotFoodDemand.priceCeiling(bot, id, quantity))) {
                val bought = buyExact(shop, stockId, quantity, quote, expectedProduction ?: production, expectedFoodIdentity)
                if (bought) delay(1.seconds)
                return bought
            }
            quantity--
        }
        return false
    }

    /**
     * Applies an exact quantity and currency ceiling to one native shop transaction without suspending.
     */
    private fun buyExact(shop: Shop, id: Int, amount: Int, maxTotalCost: Int,
                         expectedProduction: BotTradeIntentions.ProductionPurchaseLimit? = null,
                         expectedFoodIdentity: String? = null): Boolean {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        if (!BotTradeIntentions.hasLiteralSupplyDemand(bot, base) && BotGearDemand.forItem(bot, base) != null &&
            (!BotGearDemand.usableNow(bot, base) || BotGearDemand.hasUsableOwned(bot, base))) return false
        if (amount !in 1..100 || maxTotalCost < 1 || !ActionSafety.NON_COMBAT.allows(bot) ||
            bot.isConnectedPlayer && !bot.isAutomationActive ||
            bot.overlays[ShopInterface::class]?.shop !== shop) return false
        val index = shop.items.computeIndexForId(id)
        if (index < 0) return false
        val item = shop.items[index] ?: return false
        if (item.id != id || item.isDynamic || item.amount < amount ||
            bot.inventory.computeAmountForId(id).toLong() + amount > Int.MAX_VALUE ||
            !bot.inventory.hasSpaceFor(Item(id, amount))) return false
        val quoted = shop.computeBuyValue(id, amount).orElse(-1)
        val currency = shop.currency.id
        val coins = bot.inventory.computeAmountForId(currency)
        if (quoted !in 1..maxTotalCost || coins < quoted) return false
        val production = BotTradeIntentions.productionLimit(bot, base)
        if (expectedProduction != null && (production == null ||
            production.identity !== expectedProduction.identity || production.expires != expectedProduction.expires)) return false
        if (production != null && (currency != Currency.COINS.id ||
            bot.totalItemAmount(base).toLong() + amount > production.target || quoted.toLong() > production.maximumCoins ||
            (quoted.toLong() + amount - 1L) / amount > production.maximumUnitPrice)) return false
        if (expectedFoodIdentity != null && (expectedFoodIdentity != BotFoodDemand.identity(bot) ||
                !BotFoodDemand.handles(bot, base) || currency != Currency.COINS.id ||
                amount > BotFoodDemand.deficit(bot) || quoted > BotFoodDemand.allowance(bot) ||
                (quoted.toLong() + amount - 1L) / amount > BotFoodDemand.priceCeiling(bot, base, amount))) return false
        val before = bot.inventory.computeAmountForId(id)
        val bought = shop.buy(bot, index, amount)
        val spent = (coins - bot.inventory.computeAmountForId(currency)).coerceAtLeast(0)
        if (spent > 0 && production != null)
            BotTradeIntentions.recordProductionPurchase(bot, base, spent.toLong(), production.identity)
        return bought && bot.inventory.computeAmountForId(id) == before + amount && spent == quoted
    }

    /**
     * Attempts to purchase 1 of [id] from the currently open shop.
     */
    fun buy1(id: Int) = buy(id, 1)

    /**
     * Attempts to purchase 5 of [id] from the currently open shop.
     */
    fun buy5(id: Int) = buy(id, 5)

    /**
     * Attempts to purchase 10 of [id] from the currently open shop.
     */
    fun buy10(id: Int) = buy(id, 10)

    /**
     * Attempts to purchase 100 of [id] from the currently open shop.
     */
    fun buy100(id: Int) = buy(id, 100)

    /**
     * Attempts to sell 1 of [id] to the currently open shop.
     */
    fun sell1(id: Int) = sell(id, 1)

    /**
     * Attempts to sell 5 of [id] to the currently open shop.
     */
    fun sell5(id: Int) = sell(id, 5)

    /**
     * Attempts to sell 10 of [id] to the currently open shop.
     */
    fun sell10(id: Int) = sell(id, 10)

    /**
     * Attempts to sell up to 100 of [id] to the currently open shop.
     */
    fun sell100(id: Int) = sell(id, 100)

    /**
     * Attempts to purchase either 1, 5, 10, or 100 of an item.
     */
    private fun buy(id: Int, amount: Int): SuspendableFuture {
        // Check if a shop is open.
        val shopInterface = bot.overlays[ShopInterface::class] ?: return SuspendableFutureFailed

        bot.log("Buying $amount of ${itemName(id)}.")
        val shopIndex = shopInterface.shop.items.computeIndexForId(shopInterface.shop.stockIdFor(id))
        if (shopIndex == -1) {
            // Shop doesn't have the item.
            bot.log("Shop doesn't have that item.")
            return SuspendableFutureFailed
        }
        val shopItem = shopInterface.shop.items[shopIndex]
        if (shopItem == null || shopItem.amount < 1) {
            bot.log("Shop doesn't have that item in stock.")
            return SuspendableFutureFailed
        }

        // Only require enough room for one item here.
        //
        // Shop.buy already clamps bulk purchases to the amount that actually fits in the inventory. Checking against the entire
        // shop stack would incorrectly reject something like Buy 1 on a non-stackable item when the shop currently stocks 50.
        if (!bot.inventory.hasSpaceFor(shopItem.withAmount(1))) {
            bot.log("Not enough inventory space to buy this item.")
            return SuspendableFutureFailed
        }

        val amountBefore = bot.inventory.computeAmountForId(id)
        val boughtItemCond = SuspendableCondition { bot.inventory.computeAmountForId(id) > amountBefore }
        when (amount) {
            1 -> bot.output.sendItemWidgetClick(2, shopIndex, 3900, id)
            5 -> bot.output.sendItemWidgetClick(3, shopIndex, 3900, id)
            10 -> bot.output.sendItemWidgetClick(4, shopIndex, 3900, id)
            100 -> bot.output.sendItemWidgetClick(5, shopIndex, 3900, id)
            else -> throw IllegalStateException("Invalid amount.")
        }
        return boughtItemCond.submit(5) // Unsuspend when the inventory amount increases.
    }

    /**
     * Attempts to sell either 1, 5, 10, or 100 of an item.
     */
    private fun sell(id: Int, amount: Int): SuspendableFuture {
        if (bot.preferences.isMerchant) return SuspendableFutureFailed
        // Check if a shop is open.
        val shopInterface = bot.overlays[ShopInterface::class] ?: return SuspendableFutureFailed

        val definition = itemDef(id)
        if (shopInterface.shop.buyPolicy == BuyPolicy.ALL && !definition.isStackable && definition.notedId.isPresent) {
            bot.log("I need to withdraw ${itemName(id)} as notes before selling here.")
            return SuspendableFutureFailed
        }

        bot.log("Selling $amount of ${itemName(id)}.")
        val inventoryIndex = bot.inventory.computeIndexForId(id)
        if (inventoryIndex == -1) {
            // Bot doesn't have the item.
            bot.log("I don't have that item.")
            return SuspendableFutureFailed
        }
        if (!shopInterface.shop.computeCanSell(id)) {
            bot.log("I cannot sell ${itemName(id)} item here.")
            return SuspendableFutureFailed
        }

        val amountBefore = bot.inventory.computeAmountForId(id)
        when (amount) {
            1 -> bot.output.sendItemWidgetClick(2, inventoryIndex, 3823, id)
            5 -> bot.output.sendItemWidgetClick(3, inventoryIndex, 3823, id)
            10 -> bot.output.sendItemWidgetClick(4, inventoryIndex, 3823, id)
            100 -> bot.output.sendItemWidgetClick(5, inventoryIndex, 3823, id)
            else -> throw IllegalStateException("Invalid amount.")
        }
        val soldItemCond = SuspendableCondition { bot.inventory.computeAmountForId(id) < amountBefore }
        return soldItemCond.submit(5) // Unsuspend when the inventory amount decreases.
    }

    /**
     * Keeps the one-item acquisition API used by tool selection.
     */
    suspend fun obtainWantedItem(id: Int): Boolean = obtainWantedItem(id, 1)

    /**
     * Obtains the minimum carried quantity from owned stock, direct trades, or the item's other sources.
     */
    suspend fun obtainWantedItem(id: Int, amount: Int): Boolean {
        require(amount > 0)
        BotTradeIntentions.recordSupplies(bot, listOf(Item(id, amount)), stockTarget = amount)
        return id in obtainWantedItems(mapOf(id to amount))
    }

    /**
     * Prepares a wanted-item trade so a caller can verify a complete basket before scheduling the first visit.
     */
    internal fun wantedItemTrade(id: Int, target: Int, deadline: Long): TradeBotScript? =
        TradeBotScript.buySpecific(bot, id, target, deadline)

    /**
     * Queues a prepared wanted-item trade for the time still available to its owner.
     */
    internal fun obtainWantedItem(trade: TradeBotScript, time: Duration): Boolean {
        if (time <= Duration.ZERO) return false
        trade.duration = time
        bot.scriptStack.pushHead(trade)
        return true
    }

    /**
     * Queues a direct purchase using the production owner's recorded deadline and spending limits.
     */
    internal fun obtainWantedItem(plan: ProductionPlan, id: Int, target: Int, duration: Duration): Boolean {
        val visit = minOf(duration, TRADE_TRIP_TIMEOUT,
            (plan.supplyDeadline - System.currentTimeMillis()).milliseconds)
        if (visit <= Duration.ZERO) return false
        val trade = TradeBotScript.buySpecific(bot, id, target, plan.supplyDeadline,
            quotedUnitPrice = plan.maximumUnitPrices[id], demandAwareFire = plan.takeIf { it.demandAwareFire }) ?: return false
        return obtainWantedItem(trade, visit)
    }

    /**
     * Obtains one usable tool from real finite sources without recording every failed tier as an exact supply.
     * The caller's saved absolute deadline also bounds child trading; each shop action retains native price,
     * access, capacity and payment guards. A funded generated bid can remain while ordinary work resumes.
     */
    suspend fun obtainGeneratedTool(ordered: List<Int>, deadlineMillis: Long): Int? {
        if (ordered.isEmpty() || deadlineMillis <= System.currentTimeMillis()) return null
        val key = BotGearDemand.toolKey(ordered)
        val need = BotGearDemand.record(bot, key, ordered.first(), ordered) ?: return null
        val coins = minOf(need.maximumCoins, BotGearDemand.allowance(bot))
        if (coins < 1) return null
        var trip = toolTrip(ordered, coins, deadlineMillis)
        if (trip != null && !carriesFor(trip)) {
            // The bank may lie the other way, so the shop is chosen again from where the walk to it starts.
            if (!stageToolCoins(trip, coins)) return null
            trip = toolTrip(ordered, coins, deadlineMillis)
        }
        if (bot.scriptStack.current()?.isPaused() == true) return null
        for (id in ordered) {
            if (deadlineMillis <= System.currentTimeMillis()) return null
            if (!BotGearDemand.usableNow(bot, id)) continue
            if (BotGearDemand.deficit(bot, id) < 1 && bot.totalItemAmount(id) < 1) return null
            // One planned shop visit replaces a try at every tier. An owned copy is still collected.
            val visit = trip?.takeIf { it.id == id }
            if (visit == null && bot.totalItemAmount(id) < 1) continue
            val remaining = deadlineMillis - System.currentTimeMillis()
            if (remaining <= 0L) return null
            val acquired = withTimeoutOrNull(remaining) {
                obtainQuotedItems(mapOf(id to 1), coins, mapOf(id to (visit?.price ?: coins.toLong())), {},
                    bankSupplies = false, shop = visit?.shop)
            }.orEmpty()
            if (id in acquired) return id
            if (bot.scriptStack.current()?.isPaused() == true) return null
        }
        if (need.selected >= 0 && BotGearDemand.deficit(bot, need.selected) > 0 &&
            deadlineMillis > System.currentTimeMillis()) {
            TradeBotScript.buySpecific(bot, need.selected, 1, deadlineMillis)?.let {
                bot.scriptStack.pushHead(it)
            }
        }
        return null
    }

    /**
     * Picks where to buy one tool. Every shop that sells a tool the bot can use and pay has its walk planned, and
     * the best tool within a trip's walk wins, the shorter walk between equals. A cheaper shop further away is not
     * worth the time for one tool, and nobody shops for one in the Wilderness.
     *
     * @param ordered The tools the caller accepts, best first.
     * @return The visit, or `null` if no such shop is within a trip's walk.
     */
    private suspend fun toolTrip(ordered: List<Int>, coins: Int, deadlineMillis: Long): ToolTrip? {
        // A walk that would not fit in what is left of the trip is not started.
        val walk = minOf(TOOL_TRIP_WALK,
            (deadlineMillis - System.currentTimeMillis()) / 1000.0 / SECONDS_PER_WALK_COST)
        val best = LinkedHashMap<Shop, ToolTrip>()
        for ((rank, id) in ordered.withIndex()) {
            if (!BotGearDemand.usableNow(bot, id)) continue
            for (quote in BotSupplySources.visits(bot, id, 1)) {
                val shop = quote.shop ?: continue
                if (quote.unitPrice !in 1..coins.toLong() || shop in best) continue
                val seller = visits.seller(shop) ?: continue
                if (WildernessLocatableController.inside(seller)) continue
                best[shop] = ToolTrip(id, rank, shop, quote.unitPrice, seller)
            }
        }
        val planned = best.values.map { it to WebWalker.planAsync(bot, it.seller) }
        val chosen = planned.mapNotNull { (trip, plan) ->
            val cost = try {
                plan.await()?.cost
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            cost?.takeIf { it <= walk }?.let { trip to it }
        }.minWithOrNull(compareBy<Pair<ToolTrip, Double>> { it.first.rank }.thenBy { it.second })
        if (chosen == null) {
            bot.log(if (best.isEmpty()) "Tool trip: no shop sells a tool I can use and pay for."
                else "Tool trip: no shop with a usable tool within a walk (${best.size} further away).")
            return null
        }
        val (visit, cost) = chosen
        bot.log("Tool trip: buying ${itemName(visit.id)} at ${visit.shop.name} (walk ${cost.toInt()}).")
        return visit
    }

    private fun carriesFor(trip: ToolTrip): Boolean =
        bot.inventory.computeAmountForId(Currency.COINS.id) >= trip.price &&
            bot.inventory.hasSpaceFor(Item(trip.shop.stockIdFor(trip.id)))

    /**
     * Visits the bank for the coins a tool costs, and for room to carry it, before the walk to its shop.
     */
    private suspend fun stageToolCoins(trip: ToolTrip, coins: Int): Boolean {
        val currency = Currency.COINS.id
        if (!handler.banking.travelToBankOpen() || !ActionSafety.NON_COMBAT.await(bot)) return false
        handler.banking.clickBankingMode(false)
        if (!bot.inventory.hasSpaceForAll(listOf(Item(trip.shop.stockIdFor(trip.id)), Item(currency))) &&
            !handler.banking.depositInventory(setOf(trip.id, currency))) return false
        val held = bot.inventory.computeAmountForId(currency)
        val wallet = minOf(coins.toLong(), held.toLong() + bot.bank.computeAmountForId(currency))
        val missing = (wallet - held).coerceAtLeast(0L).toInt()
        return missing == 0 || handler.banking.withdraw(Item(currency, missing))
    }

    /**
     * Attempts to carry or equip one of each requested item, returning the ids available when the attempt ends.
     * Unavailable items do not prevent attempts to obtain the rest of the basket.
     */
    suspend fun obtainWantedItems(ids: Collection<Int>): Set<Int> = obtainWantedItems(ids.associateWith { 1 })

    /**
     * Attempts the requested minimum carried quantities through owned bank stock and normal shop purchases.
     * Each purchase rechecks access, stock, price, funds, capacity and actual inventory progress.
     * Basket items remain carried when depositing other inventory. Partial purchases remain owned on failure;
     * the returned ids meet their targets when the attempt ends. Banking, travel and purchases share a
     * two-minute deadline, with a third minute available when a brass key still needs to be obtained.
     */
    suspend fun obtainWantedItems(amounts: Map<Int, Int>): Set<Int> = obtainWantedItems(amounts, null)

    /**
     * Obtains owned stock normally, then buys only from GP shops within one shared spending limit.
     * Missing unit ceilings prohibit purchases of that item. Every native purchase rechecks the current quote
     * after travel and executes synchronously within its total and unit ceilings, in batches of at most one hundred.
     * Partial purchases remain owned; the ordinary unguarded acquisition API retains its existing behavior.
     */
    suspend fun obtainWantedItems(amounts: Map<Int, Int>, maximumCoins: Int,
                                  maximumUnitPrices: Map<Int, Long>,
                                  recordSpending: (Int) -> Unit = {}): Set<Int> =
        obtainQuotedItems(amounts, maximumCoins, maximumUnitPrices, recordSpending, bankSupplies = false)

    /**
     * Buys under the production plan's limits, allowing a banked lot to span several inventories.
     */
    internal suspend fun obtainWantedItems(plan: ProductionPlan, bankSupplies: Boolean): Set<Int> =
        obtainQuotedItems(plan.targets(), plan.remainingCoins.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            plan.maximumUnitPrices, {}, bankSupplies)

    private suspend fun obtainQuotedItems(amounts: Map<Int, Int>, maximumCoins: Int,
                                          maximumUnitPrices: Map<Int, Long>, recordSpending: (Int) -> Unit,
                                          bankSupplies: Boolean, shop: Shop? = null): Set<Int> {
        require(maximumCoins >= 0)
        require(maximumUnitPrices.values.all { it > 0L })
        val limits = amounts.keys.mapNotNull { id ->
            BotTradeIntentions.productionLimit(bot, id)?.let { id to it }
        }.toMap()
        return obtainWantedItems(amounts,
            PurchaseBudget(maximumCoins, maximumUnitPrices.toMap(), recordSpending, limits,
                amounts.keys.mapNotNull { id -> BotFoodDemand.identity(bot)?.takeIf { BotFoodDemand.handles(bot, id) }
                    ?.let { id to it } }.toMap(), bankSupplies, shop))
    }

    /**
     * Sources a production basket before its deadline. Each item can queue one direct trade
     * before normal shop acquisition. The caller rechecks owned inputs when it resumes, including partial fills.
     */
    internal suspend fun obtainWantedItems(amounts: Map<Int, Int>, deadlineMillis: Long): Set<Int> {
        val remaining = deadlineMillis - System.currentTimeMillis()
        if (remaining <= 0L) return emptySet()
        BotTradeIntentions.recordSupplies(bot, amounts.map { (id, amount) -> Item(id, amount) }, stockTarget = 1)
        return withTimeoutOrNull(remaining) {
            val hasNotes = amounts.keys.any { id ->
                val note = ItemDefinition.ALL.get(id).map { it.notedId.orElse(-1) }.orElse(-1)
                note >= 0 && (bot.inventory.contains(note) || bot.bank.contains(note))
            }
            if (hasNotes && !handler.banking.travelToBankDepositAll())
                return@withTimeoutOrNull emptySet()
            obtainWantedItems(amounts, null, deadlineMillis)
            amounts.filter { (id, amount) -> bot.inventory.computeAmountForId(id).toLong() +
                bot.bank.computeAmountForId(id) + bot.equipment.computeAmountForId(id) >= amount }.keys
        }.orEmpty()
    }

    private suspend fun obtainWantedItems(amounts: Map<Int, Int>, budget: PurchaseBudget?,
                                          deadlineMillis: Long = 0L): Set<Int> {
        require(amounts.values.all { it > 0 })
        val targets = amounts.toMap()
        fun acquired() = targets.filter { (id, amount) ->
            supplyCount(id, budget?.bankSupplies == true) >= amount
        }.keys
        val owner = if (budget == null) bot.scriptStack.current()?.takeUnless { it is TradeBotScript } else null
        val attempted = owner?.let { supplyAttempts.getOrPut(it) { hashMapOf() } }
        if (acquired().size == targets.size) {
            attempted?.keys?.removeAll(targets.keys)
            return targets.keys
        }
        val needsBrassKey = budget == null && deadlineMillis == 0L && targets[BrassKeyDoor.KEY] == 1 && BrassKeyDoor.KEY !in acquired()
        val timeout = if (needsBrassKey) SUPPLY_TRIP_TIMEOUT + 1.minutes else SUPPLY_TRIP_TIMEOUT
        val production = deadlineMillis > 0L
        val shopBudget = if (production) {
            val prices = targets.mapNotNull { (id, amount) ->
                BotSupplySources.quote(bot, id, amount)?.let { id to it.maximumUnitPrice }
            }.toMap()
            val coins = Currency.COINS.id
            val allowance = ((bot.inventory.computeAmountForId(coins).toLong() +
                bot.bank.computeAmountForId(coins)) * BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toInt()
            PurchaseBudget(allowance, prices, {}, emptyMap(), emptyMap())
        } else budget
        withTimeoutOrNull(timeout) {
            try {
                for ((id, amount) in targets) {
                    if (!ActionSafety.NON_COMBAT.await(bot)) break
                    if (id in acquired()) {
                        attempted?.remove(id)
                        continue
                    }
                    val banked = bot.bank.computeAmountForId(id).toLong() + bot.inventory.computeAmountForId(id)
                    val dustyKey = !production && amount == 1 && id == BotTaverleyKeys.DUSTY_KEY
                    val key = dustyKey || (!production && amount == 1 && id == BrassKeyDoor.KEY)
                    val utilitySource = BotUtilityPurchases.shopCeiling(bot, id)
                    if (production && banked >= amount) {
                        attempted?.remove(id)
                        continue
                    }
                    val mayTrade = !production || id != Currency.COINS.id &&
                        ItemDefinition.ALL.get(id).map { it.isTradeable }.orElse(false)
                    if (attempted != null && id !in attempted && banked < amount && mayTrade &&
                        (production || key || utilitySource == null)) {
                        val tripDeadline = System.currentTimeMillis() + TRADE_TRIP_TIMEOUT.inWholeMilliseconds
                        val deadline = if (production) minOf(deadlineMillis, tripDeadline) else tripDeadline
                        val trade = TradeBotScript.buySpecific(bot, id, amount, deadline)
                        if (trade != null) {
                            attempted[id] = SupplyAttempt.TRADE
                            trade.duration = TRADE_TRIP_TIMEOUT
                            bot.scriptStack.pushHead(trade)
                            return@withTimeoutOrNull
                        }
                    }
                    if (dustyKey && banked == 0L && attempted != null &&
                        attempted[id] != SupplyAttempt.VELRAK && BotTaverleyKeys.canAttempt(bot)) {
                        attempted[id] = SupplyAttempt.VELRAK
                        bot.scriptStack.pushHead(ObtainDustyKeyBotScript(bot, targets.keys))
                        return@withTimeoutOrNull
                    }
                    // Complete this item's fallback before another supply script can pause the basket.
                    try {
                        acquireWantedItem(id, amount, targets.keys, shopBudget)
                    } finally {
                        if (utilitySource != null && id !in acquired()) BotUtilityPurchases.shopFailed(bot, id)
                    }
                    if (id in acquired()) attempted?.remove(id)
                }
            } finally {
                bot.overlays.closeWindows()
            }
        }
        return acquired()
    }

    /**
     * Attempts one target while preserving the rest of the basket during banking.
     */
    private suspend fun acquireWantedItem(id: Int, amount: Int, basket: Set<Int>, budget: PurchaseBudget?): Boolean {
        if (budget?.bankSupplies == true) {
            return supplyCount(id, bankSupplies = true) >= amount || acquireQuotedItem(id, amount, basket, budget)
        }
        fun carried() = bot.inventory.computeAmountForId(id).toLong() + bot.equipment.computeAmountForId(id)
        if (carried() >= amount) return true
        if (!ActionSafety.NON_COMBAT.await(bot)) return false
        if (!withdrawWantedStock(id, amount, basket)) return false
        if (carried() >= amount) return true
        if (budget != null) return acquireQuotedItem(id, amount, basket, budget)
        if (id == BrassKeyDoor.KEY && amount == 1 && BotBrassKeys.obtain(bot, basket)) return true
        if (!ActionSafety.NON_COMBAT.allows(bot)) return false
        val shops = world.shops.values().filter { it.npcSellers.isNotEmpty() && it.items.computeAmountForId(it.stockIdFor(id)) > 0 }
            .sortedWith(compareBy<io.luna.game.model.item.shop.Shop> { it.currency.id != 995 }
                .thenBy { it.computeBuyValue(it.stockIdFor(id), 1).orElse(Int.MAX_VALUE) })
        if (shops.isEmpty()) return id == 1793 && acquireWoadLeaves(amount, basket)
        bot.actions.interruptWeak()
        bot.overlays.closeWindows()
        for (shop in shops) {
            while (carried() < amount) {
                if (!ActionSafety.NON_COMBAT.await(bot)) return false
                val stockId = shop.stockIdFor(id)
                if (shop.items.computeAmountForId(stockId) < 1) break
                val price = shop.computeBuyValue(stockId, 1).orElse(-1)
                if (price < 0) break
                val currency = shop.currency.id
                val heldCoins = bot.inventory.computeAmountForId(currency)
                if (heldCoins.toLong() + bot.bank.computeAmountForId(currency) < price) break
                if (heldCoins < price || !bot.inventory.hasSpaceFor(Item(stockId))) {
                    if (!handler.banking.travelToBankOpen()) break
                    handler.banking.clickBankingMode(false)
                    if (!bot.inventory.hasSpaceForAll(listOf(Item(stockId), Item(currency, maxOf(1, price))))) {
                        if (!handler.banking.depositInventory(basket + currency)) break
                    }
                    // Carry enough for this purchase target instead of returning to the bank for every rune.
                    if (carried() >= amount) return true
                    val needed = (amount - carried()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val stocked = shop.items.computeAmountForId(stockId)
                    if (stocked < 1) break
                    val quoted = shop.computeBuyValue(stockId, minOf(needed, stocked)).orElse(price)
                    val wallet = minOf(heldCoins.toLong() + bot.bank.computeAmountForId(currency),
                        maxOf(price.toLong(), quoted.toLong() + needed)).coerceAtMost(Int.MAX_VALUE.toLong())
                    val missing = (wallet - bot.inventory.computeAmountForId(currency)).coerceAtLeast(0).toInt()
                    if (missing > 0 && !handler.banking.withdraw(Item(currency, missing))) break
                }
                if (!ActionSafety.NON_COMBAT.await(bot)) return false
                if (travelToShop(shop) == null) break
                val before = carried()
                val remaining = amount - before
                if (remaining <= 0) return true
                val bought = buyUpTo(shop, id, remaining.coerceAtMost(100L).toInt(),
                    bot.inventory.computeAmountForId(currency))
                if (bot.overlays[ShopInterface::class]?.shop !== shop || !bought) break
                if (carried() == before && !withdrawWantedStock(id, amount, basket)) break
                if (carried() <= before) break
            }
            if (carried() >= amount) return true
        }
        return id == 1793 && acquireWoadLeaves(amount, basket)
    }

    /**
     * Deposits any notes and withdraws the working quantity through the native bank.
     */
    private suspend fun withdrawWantedStock(id: Int, amount: Int, basket: Set<Int>): Boolean {
        val note = ItemDefinition.ALL.get(id).map { it.notedId.orElse(-1) }.orElse(-1)
        val noted = if (note >= 0 && note != id) bot.inventory.computeAmountForId(note) else 0
        if (noted == 0 && !bot.bank.contains(id)) return true
        if (!handler.banking.travelToBankOpen()) return false
        if (noted > 0 && !handler.banking.deposit(Item(note, noted))) return false
        handler.banking.clickBankingMode(false)
        val missing = amount.toLong() - bot.inventory.computeAmountForId(id) - bot.equipment.computeAmountForId(id)
        val banked = minOf(bot.bank.computeAmountForId(id).toLong(), missing).toInt()
        if (banked <= 0) return true
        if (!bot.inventory.hasSpaceFor(Item(id, banked)) &&
            !handler.banking.depositInventory(basket + Currency.COINS.id)) return false
        return handler.banking.withdraw(Item(id, banked))
    }

    private fun supplyCount(id: Int, bankSupplies: Boolean): Long =
        if (bankSupplies) bot.totalItemAmount(id).toLong()
        else bot.inventory.computeAmountForId(id).toLong() + bot.equipment.computeAmountForId(id)

    /**
     * Stages only authorized GP and banks a bulk lot when more shop inventory space is needed.
     * Native quoted purchases cannot race another queued shop click between price validation and payment.
     */
    private suspend fun acquireQuotedItem(id: Int, amount: Int, basket: Set<Int>, budget: PurchaseBudget): Boolean {
        val ceiling = budget.maximumUnitPrices[id] ?: return false
        val coins = Currency.COINS.id
        if (id == coins || budget.remainingCoins < 1) return false
        val keep = if (budget.bankSupplies) setOf(coins) else basket + coins
        fun owned() = supplyCount(id, budget.bankSupplies)
        val shops = budget.shop?.let { listOf(it) } ?: world.shops.values().filter {
            it.currency == Currency.COINS && it.npcSellers.isNotEmpty() && it.items.computeAmountForId(it.stockIdFor(id)) > 0
        }.mapNotNull { shop -> shopDistance(shop)?.let { shop to it } }
            .sortedWith(compareBy<Pair<Shop, Long>> { (shop) ->
                shop.computeBuyValue(shop.stockIdFor(id), 1).orElse(Int.MAX_VALUE)
            }.thenBy { it.second }).map { it.first }
        bot.actions.interruptWeak()
        bot.overlays.closeWindows()
        for (shop in shops) {
            while (owned() < amount && budget.remainingCoins > 0) {
                if (!ActionSafety.NON_COMBAT.await(bot)) return false
                val stockId = shop.stockIdFor(id)
                if (shop.items.computeAmountForId(stockId) < 1) break
                val price = shop.computeBuyValue(stockId, 1).orElse(-1)
                if (price < 1 || price.toLong() > ceiling || price > budget.remainingCoins) break
                val held = bot.inventory.computeAmountForId(coins)
                if (held.toLong() + bot.bank.computeAmountForId(coins) < price) break
                if (held < price || !bot.inventory.hasSpaceFor(Item(stockId))) {
                    if (!handler.banking.travelToBankOpen() || !ActionSafety.NON_COMBAT.await(bot)) break
                    handler.banking.clickBankingMode(false)
                    if (!bot.inventory.hasSpaceForAll(listOf(Item(stockId), Item(coins))) &&
                        !handler.banking.depositInventory(keep)) break
                    if (!ActionSafety.NON_COMBAT.await(bot)) return false
                    if (owned() >= amount) return true
                    val wallet = minOf(budget.remainingCoins.toLong(),
                        bot.inventory.computeAmountForId(coins).toLong() + bot.bank.computeAmountForId(coins))
                    val missing = (wallet - bot.inventory.computeAmountForId(coins)).coerceAtLeast(0L).toInt()
                    if (missing > 0 && !handler.banking.withdraw(Item(coins, missing))) break
                }
                if (!ActionSafety.NON_COMBAT.await(bot)) return false
                if (travelToShop(shop) == null) break
                val before = owned()
                val production = BotTradeIntentions.productionLimit(bot, id)
                val captured = budget.productionLimits[id]
                if (captured != null && (production == null || production.expires != captured.expires ||
                    production.identity !== captured.identity)) break
                val deficit = production?.let { (it.target.toLong() - bot.totalItemAmount(id)).coerceAtLeast(0L) }
                    ?: Int.MAX_VALUE.toLong()
                val foodIdentity = budget.foodIdentities[id]
                if (foodIdentity != null && (foodIdentity != BotFoodDemand.identity(bot) || !BotFoodDemand.handles(bot, id))) break
                val foodDeficit = if (foodIdentity == null) Long.MAX_VALUE else BotFoodDemand.deficit(bot).toLong()
                val unitCeiling = minOf(ceiling, production?.maximumUnitPrice ?: Long.MAX_VALUE)
                val maximum = minOf((amount - before).coerceAtLeast(0L),
                    shop.items.computeAmountForId(stockId).toLong(), 100L, deficit, foodDeficit).toInt()
                val wallet = minOf(budget.remainingCoins.toLong(), bot.inventory.computeAmountForId(coins).toLong(),
                    production?.maximumCoins ?: Long.MAX_VALUE,
                    if (foodIdentity == null) Long.MAX_VALUE else BotFoodDemand.allowance(bot).toLong()).toInt()
                var quantity = maximum
                var quote = -1
                while (quantity > 0) {
                    quote = shop.computeBuyValue(stockId, quantity).orElse(-1)
                    if (quote in 1..wallet &&
                        quote.toLong() <= unitCeiling.coerceAtMost(Int.MAX_VALUE.toLong()) * quantity &&
                        bot.inventory.hasSpaceFor(Item(stockId, quantity))) break
                    quantity--
                }
                if (quantity < 1) break
                val beforeCoins = bot.inventory.computeAmountForId(coins)
                val bought = buyQuoted(shop, stockId, quantity, quote, captured ?: production)
                val spent = (beforeCoins - bot.inventory.computeAmountForId(coins)).coerceAtLeast(0)
                budget.remainingCoins = (budget.remainingCoins - spent).coerceAtLeast(0)
                if (spent > 0) budget.recordSpending(spent)
                if (!bought) break
                if (!budget.bankSupplies && stockId != id && !withdrawWantedStock(id, amount, basket)) break
                if (owned() <= before) break
                delay(1.seconds)
            }
            if (owned() >= amount) return true
        }
        return false
    }

    /**
     * Fulfils real woad demand through Wyson's native twenty-coin offer for two leaves. Only owned coins are
     * withdrawn, other requested basket items remain carried, and every purchase verifies actual leaf progress.
     * The caller's shared acquisition deadline includes banking, webwalking and all dialogue attempts.
     */
    private suspend fun acquireWoadLeaves(amount: Int, basket: Set<Int>): Boolean {
        val leaf = 1793
        val coins = 995
        val response = "Yes please, I need woad leaves."
        val offer = "How about 20 coins?"
        fun carried() = bot.inventory.computeAmountForId(leaf)
        while (carried() < amount) {
            if (!ActionSafety.NON_COMBAT.await(bot)) return false
            val funds = bot.inventory.computeAmountForId(coins).toLong() + bot.bank.computeAmountForId(coins)
            if (funds < 20) return false
            if (bot.inventory.computeAmountForId(coins) < 20 || !bot.inventory.hasSpaceFor(Item(leaf, 2))) {
                if (!handler.banking.travelToBankOpen()) return false
                handler.banking.clickBankingMode(false)
                if (!bot.inventory.hasSpaceForAll(listOf(Item(leaf, 2), Item(coins))) &&
                    !handler.banking.depositInventory(basket + coins)) return false
                val needed = (amount.toLong() - carried()).coerceAtLeast(0)
                if (needed == 0L) return true
                val wallet = minOf(funds, ((needed + 1) / 2) * 20, Int.MAX_VALUE.toLong())
                val missing = (wallet - bot.inventory.computeAmountForId(coins)).coerceAtLeast(0).toInt()
                if (missing > 0 && !handler.banking.withdraw(Item(coins, missing))) return false
            }
            if (!bot.inventory.hasSpaceFor(Item(leaf, 2)) || bot.inventory.computeAmountForId(coins) < 20) return false
            bot.overlays.closeWindows()
            if (!handler.webWalkTo(SubZone.FALADOR_EAST_BANK)) return false
            val npc = world.locator.findNearestNpc(SubZone.FALADOR_EAST_BANK.inside, 80) {
                it.id == 36 && it.state == EntityState.ACTIVE
            } ?: return false
            if (!handler.interactions.approach(npc, timeout = 60.seconds,
                    canContinue = { ActionSafety.NON_COMBAT.allows(bot) })) return false
            if (!bot.inventory.hasSpaceFor(Item(leaf, 2)) || bot.inventory.computeAmountForId(coins) < 20) return false
            val before = carried()
            var queue: DialogueQueue? = null
            var pageOwned: DialogueInterface? = null
            var optionSelected: OptionDialogue? = null
            var step = 0
            var replacementExpected = false
            val previous = bot.dialogues
            try {
                if (!handler.interactions.interact(1, npc) { ActionSafety.NON_COMBAT.allows(bot) }) return false
                while (ActionSafety.NON_COMBAT.allows(bot) && carried() == before) {
                    val page = bot.overlays.getOverlay(DialogueInterface::class.java)
                    val expected = when (page) {
                        is NpcDialogue -> page.npcId == 36
                        is PlayerDialogue -> page.lines == listOf(if (step >= 2) offer else response)
                        is OptionDialogue -> page === optionSelected || (if (step == 0) response else offer) in page.options
                        else -> false
                    }
                    val current = bot.dialogues
                    if (queue == null) {
                        if (expected && current != null && current !== previous) queue = current
                    } else if (current !== queue) {
                        if (!replacementExpected || !expected || current == null) return false
                        queue = current
                        replacementExpected = false
                    }
                    if (queue != null && page != null) {
                        if (!expected) return false
                        pageOwned = page
                        if (page is OptionDialogue && page !== optionSelected) {
                            if (step >= 2 || !handler.widgets.clickDialogueOption(if (step == 0) response else offer))
                                return false
                            optionSelected = page
                            step++
                            replacementExpected = true
                        }
                    }
                    delay(1.seconds)
                }
                if (carried() <= before) return false
            } finally {
                // Close only the exact service page this attempt observed; do not advance a reward callback.
                if (queue != null && bot.dialogues === queue &&
                    bot.overlays.getOverlay(DialogueInterface::class.java) === pageOwned) {
                    bot.overlays.closeWindows()
                    bot.resetDialogues()
                }
            }
        }
        return true
    }
}
