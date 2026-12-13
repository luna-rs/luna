package api.bot.action.trading

import api.attr.Attr
import api.bot.action.BotBankSpace
import api.bot.action.trading.BotTradeSpeechPool.BotTradeSpeech
import api.predef.*
import api.predef.ext.*
import com.google.common.math.IntMath
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemPriority
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivityWeights
import io.luna.game.model.mob.bot.io.BotOutputMessageHandler.ChatColor
import io.luna.game.model.mob.bot.io.BotOutputMessageHandler.ChatEffect
import io.luna.util.NumberUtils
import io.luna.util.StringUtils
import game.player.item.consume.potion.PotionFamily

/**
 * Prepares trade advertisements, candidate offers, and expected trade returns for bots.
 *
 * Builds trade data for buying, selling, and merchanting without performing the exchange.
 * Callers must validate available items, quantities, and payment when executing the trade.
 *
 * Merchant buying uses [Int.MAX_VALUE] as an unrestricted demand marker. Sale offers contain only surplus stock
 * available in the bank or inventory; equipped and dynamic items are excluded from transferable quantities.
 *
 * @author lare96
 */
object BotTradeManager {

    private var catalogueEconomy: WorldEconomy? = null
    private var catalogueUpdatedAt = 0L
    private var popularCatalogue = emptyList<Int>()

    /** The configured minimum trade-offer value, in coins. */
    internal const val MINIMUM_OFFER_VALUE = 10L
    private const val NATIVE_SALE_MINIMUM_VALUE = 1_000.0
    private const val NATIVE_SALE_MINIMUM_QUANTITY = 100

    /** The configured wait duration for trade requests, in seconds. */
    internal const val REQUEST_WAIT_SECONDS = 30

    /** The configured wait duration for the trade-offer stage, in seconds. */
    internal const val OFFER_WAIT_SECONDS = 60

    /** The configured wait duration for trade confirmation, in seconds. */
    internal const val CONFIRM_WAIT_SECONDS = 60

    /** The expected-value multiplier used by normal scrutiny when validating sale returns. */
    internal const val NORMAL_SELLING_ATTENTION = 0.75

    /** The expected-value multiplier used by trustworthy scrutiny when validating sale returns. */
    internal const val TRUSTWORTHY_SELLING_ATTENTION = 0.55

    /** The chat colors available for generated trade advertisements. */
    private val VALID_CHAT_COLORS = ChatColor.entries.toList()

    /** The chat effects available for generated trade advertisements. */
    private val VALID_CHAT_EFFECTS =
        listOf(ChatEffect.WAVE_2, ChatEffect.SHAKE, ChatEffect.SLIDE, ChatEffect.WAVE, ChatEffect.NONE)

    /** The configured advertisement cooldown range for bots that dislike merchanting. */
    internal val HATE_COOLDOWN = 6..8

    /** The configured advertisement cooldown range for ordinary bots. */
    internal val REGULAR_COOLDOWN = 4..6

    /** The configured advertisement cooldown range for bots that like merchanting. */
    internal val MERCHANT_COOLDOWN = 2..4

    /** The configured advertisement cooldown range for bots that love merchanting. */
    internal val STRONG_MERCHANT_COOLDOWN = 1..2

    /**
     * The lazy handler attribute, also used to check for existing requests without creating a handler.
     */
    private val tradeRequestsAttribute = Attr.obj { BotTradeRequestHandler() }

    /**
     * The trade-request handler associated with each bot.
     */
    val Bot.tradeRequests by tradeRequestsAttribute

    /**
     * Expires requests on the receiving bot's game-thread tick, even while its script is not polling trades.
     * Bots that have never received or checked a request retain no handler.
     */
    @JvmStatic
    fun discardExpiredTradeRequests(bot: Bot) {
        val attributes = bot.attributes()
        val attribute = tradeRequestsAttribute.attr
        if (attributes.has(attribute)) attributes[attribute].discardExpired()
    }

    /**
     * Releases incoming requester sessions on logout without creating an unused handler.
     */
    @JvmStatic
    fun clearTradeRequests(bot: Bot) {
        val attributes = bot.attributes()
        val attribute = tradeRequestsAttribute.attr
        if (attributes.has(attribute)) attributes[attribute].clear()
    }

    /**
     * Creates a chat advertisement for the specified trade purpose.
     *
     * Merchant advertisements use generic buying or selling messages. Ordinary advertisements
     * include the item name, quantity, and unit price, followed by a randomized chat color and effect.
     * This method only constructs the message; it does not send it or enforce a cooldown.
     *
     * @param bot The bot whose advertisement is being generated.
     * @param tradeItem The advertised item for ordinary buying or selling, or `null` for merchant messages.
     * @param purpose The buying or selling purpose of the advertisement.
     * @return The generated trade message and its chat formatting.
     * @throws IllegalStateException If an ordinary trade purpose is provided without an item.
     */
    fun advertiseTrade(bot: Bot, tradeItem: BotTradeItem?, purpose: BotTradePurpose): BotTradeMessage {
        val message =
            if (purpose == BotTradePurpose.MERCHANT_BUY) {
                "Buying anything"
            } else if (purpose == BotTradePurpose.MERCHANT_SELL) {
                val suffix = BotTradeSpeechPool.take(bot, BotTradeSpeech.MERCHANT_SELLING) ?: "a mix of items"
                "Selling $suffix"
            } else if (tradeItem != null) {
                // Buying/selling a single item.
                val speechContext = when (purpose) {
                    BotTradePurpose.BUY -> BotTradeSpeech.BUYING
                    BotTradePurpose.SELL -> BotTradeSpeech.SELLING
                    else -> throw IllegalStateException(
                        "If <saleItem> is not <null> then <purpose> must be <BUY> or <SELL>."
                    )
                }
                val price = NumberUtils.formatPrice(tradeItem.price)
                val header = BotTradeSpeechPool.take(bot, speechContext)
                val suffix = BotTradeSpeechPool.take(bot, BotTradeSpeech.PER_ITEM)
                val name =  StringUtils.capitalize(itemName(tradeItem.item.id))
                "$header ${if(tradeItem.item.amount > 1) StringUtils.addPlural(name) else name} $price $suffix"
            } else {
                throw IllegalStateException(
                    "If <saleItem> is <null> then <purpose> must be <MERCHANT_BUY> or <MERCHANT_SELL>."
                )
            }
        val color = VALID_CHAT_COLORS.random()
        val effect = VALID_CHAT_EFFECTS.random()
        return BotTradeMessage(StringUtils.capitalize(message), color, effect)
    }

    /**
     * Finds candidate items that the bot may contribute to a trade.
     *
     * For buying purposes, the result contains transferable coins and eligible surplus items used as payment.
     * For selling purposes, candidates are selected using the normal or merchant selling rules.
     * Merchant selling, including ordinary surplus sales by merchant accounts, uses the configured sale stack
     * limit and minimum stack value, favouring common supplies and recorded trading history.
     * Nonstackable stock without a noted form contributes one item per batch.
     * The returned items are not reserved, and their actual transferable amounts must be checked later.
     *
     * @param bot The bot preparing the offer.
     * @param priceStrategy The pricing strategy used for non-coin items.
     * @param purpose The buying or selling purpose of the trade.
     * @param nativeTrade Whether direct sellers need a qualifying stack of each bulk commodity.
     * @param routineSale Whether to size the surplus for an ordinary selling visit.
     * @return Candidate items for the bot's side of the trade.
     */
    fun computeOfferItems(bot: Bot, priceStrategy: BotTradePrice, purpose: BotTradePurpose,
                          nativeTrade: Boolean = false, routineSale: Boolean = false,
                          suppliesOnly: Boolean = false): List<BotTradeItem> {
        return when (purpose) {
            BotTradePurpose.BUY, BotTradePurpose.MERCHANT_BUY -> {
                // Buyers may pay with coins and eligible surplus stock, never retained equipment or supplies.
                val totalGold = transferableAmount(bot, 995)
                val goldItem = if (totalGold == 0) {
                    emptyList()
                } else {
                    listOf(BotTradeItem(Item(995, totalGold), 1, purpose, bot))
                }
                val stockPurpose = if (purpose == BotTradePurpose.MERCHANT_BUY) BotTradePurpose.MERCHANT_SELL
                    else BotTradePurpose.SELL
                goldItem + computeSellItems(bot, priceStrategy, stockPurpose)
            }

            // Sellers offer whatever they're selling.
            BotTradePurpose.SELL, BotTradePurpose.MERCHANT_SELL -> {
                val candidates = computeSellItems(bot, priceStrategy, purpose).let { items ->
                    if (suppliesOnly) items.filter(::bulkSupply) else items
                }
                val stock = if (purpose == BotTradePurpose.MERCHANT_SELL || bot.preferences.isMerchant) {
                    BotTradeSelection.merchantSales(candidates.map { quote ->
                        if (canSellAsStack(quote.item.itemDef)) quote
                        else BotTradeItem(Item(quote.item.id, 1), quote.price, quote.purpose, bot)
                    }, nativeTrade = nativeTrade, bulkSupplies = routineSale)
                } else if (nativeTrade) candidates.filter {
                    hasNativeSaleStock(bot, it.item.id, it.item.amount) || routineSale && bulkSupply(it)
                }
                else candidates
                if (routineSale) sizeRoutineSales(bot, stock) else stock
            }
        }
    }

    /**
     * Sizes direct market lots against funded buyers and competing advertisements.
     */
    private fun sizeRoutineSales(bot: Bot, stock: List<BotTradeItem>): List<BotTradeItem> {
        val fullSurplus by lazy {
            BotActivityWeights.needsStarterCoins(bot) || bot.bank.computeRemainingSize() <= BotBankSpace.START_FREE_SLOTS ||
                BotMerchantCapital.active(bot) && BotMerchantCapital.snapshot(bot).let { it.cashRecovery || it.stockHeavy }
        }
        val traders by lazy { NativeOutputDemand.traders(bot).toList() }
        val bids by lazy { traders.mapNotNull { it.nativeProfitBid() }.groupBy { it.item.id } }
        val fraction = BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)
        return stock.mapNotNull { quote ->
            val id = quote.item.id
            if (bulkSupply(quote)) {
                if (quote.price < 1L) return@mapNotNull null
                val limit = BotSupplyLots.limit(id, quote.price)
                val funded = bids[id].orEmpty().filter { it.price >= quote.price }
                    .sumOf { it.item.amount.toLong() }.coerceAtMost(limit.toLong()).toInt()
                val advertised = traders.mapNotNull { it.profitGatheringSupply(id) }.filter { it.price <= quote.price }
                    .sumOf { it.item.amount.toLong() }.coerceAtMost(limit.toLong()).toInt()
                val amount = BotSupplyLots.saleQuantity(quote.item.amount, limit, funded, advertised)
                return@mapNotNull if (amount >= BotSupplyLots.MIN_LOT)
                    BotTradeItem(Item(id, amount), quote.price, quote.purpose, bot) else null
            }
            if (fullSurplus) return@mapNotNull quote
            val amount = (quote.item.amount * fraction).toInt().coerceAtLeast(1)
            if (amount == quote.item.amount || !hasNativeSaleStock(bot, id, amount)) quote
            else BotTradeItem(Item(id, amount), quote.price, quote.purpose, bot)
        }
    }

    internal fun bulkSupply(quote: BotTradeItem): Boolean = quote.item.amount >= BotSupplyLots.MIN_LOT &&
        BotSupplyLots.isSupply(quote.item.id) && canSellAsStack(quote.item.itemDef)

    /**
     * Checks a direct sale's available quantity at the economy guide price for the base item.
     * Notable stock can be withdrawn as notes, and individual unnoteable items keep their existing sale rules.
     */
    internal fun hasNativeSaleStock(bot: Bot, id: Int, amount: Int): Boolean {
        if (amount <= 0) return false
        val definition = itemDef(id)
        val base = definition.unnotedId.orElse(id)
        return !canSellAsStack(definition) || amount >= NATIVE_SALE_MINIMUM_QUANTITY ||
            bot.world.economy.getRealPrice(base) * amount >= NATIVE_SALE_MINIMUM_VALUE
    }

    /**
     * Recognizes both naturally stackable items and either form of a bank note.
     */
    internal fun canSellAsStack(definition: ItemDefinition): Boolean =
        definition.isStackable || definition.notedId.isPresent || definition.unnotedId.isPresent

    /**
     * Quotes one explicitly requested ordinary sale using the same transferable-stock and reserve rules as a
     * normal marketplace visit. Targeted production sales do not inherit an unrelated merchant batch selection.
     */
    fun computeTargetedSaleItem(bot: Bot, priceStrategy: BotTradePrice, id: Int): BotTradeItem? =
        computeSellItems(bot, priceStrategy, BotTradePurpose.SELL).firstOrNull { it.item.id == id }

    /**
     * Applies the bot's spending reserve to transferable payment stock when preparing an actual buying session.
     * Accounting callers can still inspect all available stock through [computeOfferItems]. Sale quantities and
     * already sampled unit prices are unchanged; barter payment retains whole-item budget limits.
     */
    fun computeBudgetedOfferItems(bot: Bot, priceStrategy: BotTradePrice,
                                  purpose: BotTradePurpose): List<BotTradeItem> {
        val available = computeOfferItems(bot, priceStrategy, purpose)
        if (purpose != BotTradePurpose.BUY && purpose != BotTradePurpose.MERCHANT_BUY) return available
        val fraction = BotTradeIntentions.budgetFraction(bot, purpose).coerceIn(0.0, 1.0)
        val coins = available.firstOrNull { it.item.id == 995 }
            ?.let { budgetCoinOffer(bot, it.item.amount, purpose, fraction) }
        return listOfNotNull(coins) + spendingStock(available.filter { it.item.id != 995 }, fraction)
    }

    /**
     * Prepares cash payment using the normal spending fraction and merchant reserve.
     */
    internal fun computeBudgetedCoinOffer(bot: Bot, purpose: BotTradePurpose, purchaseId: Int? = null,
                                          maximumCoins: Int = Int.MAX_VALUE): BotTradeItem? {
        val coins = transferableAmount(bot, 995)
        if (coins == 0 || maximumCoins <= 0) return null
        val fraction = BotTradeIntentions.budgetFraction(bot, purpose).coerceIn(0.0, 1.0)
        val allowReserve = purchaseId != null && BotCashBudget.essentialQuantity(bot, purchaseId) > 0
        val offer = budgetCoinOffer(bot, coins, purpose, fraction, allowReserve) ?: return null
        return if (offer.item.amount <= maximumCoins) offer
            else BotTradeItem(offer.item.withAmount(maximumCoins), offer.price, purpose, bot)
    }

    private fun budgetCoinOffer(bot: Bot, coins: Int, purpose: BotTradePurpose, fraction: Double,
                                allowReserve: Boolean = false): BotTradeItem? {
        val spending = BotMerchantCapital.purse(bot, (coins.toDouble() * fraction).toInt()).toLong()
        val amount = if (allowReserve) spending.toInt() else minOf(spending, BotCashBudget.optionalCoins(bot)).toInt()
        return if (amount > 0) BotTradeItem(Item(995, amount), 1L, purpose, bot) else null
    }

    /**
     * Limits barter payment by value while retaining whole items and the already sampled unit quotes.
     */
    internal fun spendingStock(stock: List<BotTradeItem>, fraction: Double): List<BotTradeItem> {
        val quantities = stock.associate { it.item.id to it.item.amount }
        val prices = stock.associate { it.item.id to it.price }
        val budget = (TradeBasket.value(quantities, prices).toDouble() * fraction.coerceIn(0.0, 1.0)).toLong()
        val selected = TradeBasket.select(quantities, prices, budget)
        return stock.mapNotNull { quote ->
            selected[quote.item.id]?.let { BotTradeItem(Item(quote.item.id, it), quote.price, quote.purpose, quote.bot) }
        }
    }

    /**
     * Determines what the bot expects to receive in exchange for its offer.
     *
     * Buying purposes select candidate wanted items. Selling purposes convert the offered item values
     * into a synthetic coin entry representing the expected total trade value, rather than a demand for
     * coins specifically. Per-item values and the running total saturate at the 32-bit integer limits.
     *
     * @param bot The bot calculating its expected return.
     * @param priceStrategy The strategy used to price wanted items when buying.
     * @param purpose The buying or selling purpose of the trade.
     * @param offering The proposed items used to calculate the expected value when selling.
     * @return Candidate wanted items for buying, or a synthetic coin-value entry for selling.
     */
    fun computeExpected(bot: Bot,
                        priceStrategy: BotTradePrice,
                        purpose: BotTradePurpose,
                        offering: List<BotTradeItem>): List<BotTradeItem> {
        return when (purpose) {
            // Buyers expect whatever they're buying.
            BotTradePurpose.BUY, BotTradePurpose.MERCHANT_BUY -> affordablePurchases(
                computeBuyItems(bot, priceStrategy, purpose,
                    offering.filter { it.item.id == 995 }.sumOf { it.item.amount.toLong() }), offering)
            BotTradePurpose.SELL, BotTradePurpose.MERCHANT_SELL -> {
                // Sellers only expect gold value equivalent to what they're offering.
                // This will later be interpreted as "general value" when trading.
                var totalValue = 0
                for (item in offering) {
                    totalValue = IntMath.saturatedAdd(totalValue, item.totalPrice())
                }
                if (totalValue > 0) {
                    listOf(BotTradeItem(Item(995, totalValue), 1, purpose, bot))
                } else {
                    listOf()
                }
            }
        }
    }

    /**
     * Reserves available payment across wanted items in priority order, using the same whole-item payment
     * rules as negotiation. Unaffordable items are skipped so cheaper needs can still be selected.
     * Merchant quotes are alternatives: each may use the full budget, with the actual offer capped during negotiation.
     * Call again with actual carried stock after banking, since withdrawals can be limited by capacity.
     * @param offeredCoins Coins already on the current trade screen that still count toward the food allowance.
     */
    internal fun affordablePurchases(candidates: List<BotTradeItem>, payment: List<BotTradeItem>,
                                     offeredCoins: Long = 0L): List<BotTradeItem> {
        val remaining = payment.associate { it.item.id to it.item.amount }.toMutableMap()
        val paymentPrices = payment.associate { it.item.id to it.price }
        val selected = ArrayList<BotTradeItem>()
        val productionBudgets = HashMap<Bot, Long>()
        val potionFamilies = HashSet<Pair<Bot, PotionFamily>>()
        val foodConsumers = HashSet<Bot>()
        for (original in candidates) {
            val candidate = capProductionPurchase(original, offeredCoins) ?: continue
            val id = candidate.item.id
            val personalFood = BotFoodDemand.handles(candidate.bot, id)
            if (personalFood && candidate.bot in foodConsumers) continue
            val personalFamily = PotionFamily.forId(id)?.takeIf {
                BotPotionDemand.reserveDoses(candidate.bot, it) > 0 &&
                    !BotTradeIntentions.hasExactSupplyDemand(candidate.bot, id)
            }
            if (personalFamily != null && (candidate.bot to personalFamily) in potionFamilies) continue
            val production = BotTradeIntentions.productionLimit(candidate.bot, id)
            val budget = if (production == null) Long.MAX_VALUE else
                productionBudgets.getOrPut(candidate.bot) { production.maximumCoins }
            val amount = minOf(candidate.item.amount.toLong(), budget / candidate.price.coerceAtLeast(1L)).toInt()
            if (amount < 1) continue
            val demand = mapOf(id to amount)
            val prices = mapOf(id to candidate.price)
            val funding = if (production == null) remaining else remaining.filterKeys { it == 995 }
            val exchange = TradeBasket.exchange(demand, demand, prices, prices, funding, paymentPrices) ?: continue
            selected += BotTradeItem(Item(id, exchange.first.getValue(id)), candidate.price,
                candidate.purpose, candidate.bot)
            if (personalFamily != null) potionFamilies += candidate.bot to personalFamily
            if (personalFood) foodConsumers += candidate.bot
            if (production != null) {
                productionBudgets[candidate.bot] =
                    (budget - TradeBasket.value(exchange.second, paymentPrices)).coerceAtLeast(0L)
            }
            if (candidate.purpose != BotTradePurpose.MERCHANT_BUY) {
                for ((paymentId, amount) in exchange.second) {
                    remaining[paymentId] = remaining.getValue(paymentId) - amount
                }
            }
        }
        return selected
    }

    /**
     * Applies a finite production goal's total ownership, unit-price and shared coin limits to a captured bid.
     * Reviewed utilities also require a concrete deficit and respect currently usable shop alternatives.
     */
    internal fun capProductionPurchase(quote: BotTradeItem, offeredCoins: Long = 0L): BotTradeItem? {
        val current = BotUtilityPurchases.constrain(quote)?.let(BotPotionDemand::constrain)?.let(BotGearDemand::constrain)
            ?.let { BotFoodDemand.constrain(it, offeredCoins) } ?: return null
        val limit = BotTradeIntentions.productionLimit(current.bot, current.item.id) ?: return current
        if (limit.maximumUnitPrice < 1L || limit.maximumCoins < 1L) return null
        val price = minOf(current.price.coerceAtLeast(1L), limit.maximumUnitPrice)
        val deficit = (limit.target.toLong() - current.bot.totalItemAmount(current.item.id)).coerceAtLeast(0L)
        val count = minOf(current.item.amount.toLong(), deficit, limit.maximumCoins / price).toInt()
        return if (count < 1) null else BotTradeItem(Item(current.item.id, count), price, current.purpose, current.bot)
    }

    /**
     * Builds candidate sale items for normal or merchant selling.
     *
     * Sale candidates include acquired tradeable stock even without a wanted definition or recent price rise,
     * retaining concrete personal supplies and preferred equipment. Merchants require a resale margin while
     * ordinary sellers use their normal price strategy. Actual amounts are not reserved here.
     *
     * @param bot The bot selecting items to sell.
     * @param priceStrategy The strategy used to calculate sale prices.
     * @param purpose The selling purpose, either [BotTradePurpose.SELL] or [BotTradePurpose.MERCHANT_SELL].
     * @return All eligible sale stock, before the merchant batch is selected by [computeOfferItems].
     * @throws IllegalStateException If a buying purpose is supplied.
     */
    private fun computeSellItems(bot: Bot, priceStrategy: BotTradePrice, purpose: BotTradePurpose): List<BotTradeItem> {
        if (purpose == BotTradePurpose.BUY || purpose == BotTradePurpose.MERCHANT_BUY) {
            throw IllegalStateException("Must be a valid SELL based purpose.")
        }
        val candidates = ArrayList<BotTradeItem>()
        val merchantPrices = if (purpose == BotTradePurpose.MERCHANT_SELL) BotMerchantValuation.snapshot(bot) else null
        val retainedStock = BotTradeIntentions.retainedStock(bot)
        val ids = (bot.inventory.filterNotNull() + bot.bank.filterNotNull()).asSequence()
            .filter { !it.isDynamic && it.itemDef.isTradeable }
            .map { it.itemDef.unnotedId.orElse(it.id) }.filter { it != 995 && it != 0 }.distinct()
        for (id in ids) {
            val retained = maxOf(retainedStock[id] ?: 0,
                if (GatheringLiquidity.isEssence(id)) GatheringLiquidity.ESSENCE_WORKING_STOCK else 0)
            val note = itemDef(id).notedId.orElse(-1)
            val owned = bot.itemTracker.count(id).toLong() + if (note == -1) 0L else bot.itemTracker.count(note).toLong()
            val count = minOf(transferableAmount(bot, id),
                (owned - retained).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            if (count < 1) continue
            val guide = world.economy.getPrice(id)
            if (purpose == BotTradePurpose.SELL && guide <= 0) continue
            val quote = if (purpose == BotTradePurpose.MERCHANT_SELL)
                merchantPrices!!.sell(id, guide, priceStrategy)
            else BotMarketExperience.sell(bot, id, priceStrategy.applySell(guide))
            candidates += BotTradeItem(Item(id, count), quote, purpose, bot)
        }
        return BotTradeSelection.order(candidates)
    }


    /**
     * Protects explicit urgent personal requirements, then favours common supplies and market history.
     * Equipment upgrades and cosmetic opportunities remain eligible without overriding bulk supply selection.
     */
    internal fun prioritizePurchases(bot: Bot, candidates: List<BotTradeItem>,
                                     intentions: Map<Int, WantedItemDefinition> =
                                         BotTradeIntentions.purchases(bot).associateBy { it.id }): List<BotTradeItem> {
        val collector = BotSeasonalItems.isCollector(bot)
        return BotTradeSelection.order(candidates)
            .sortedWith(compareByDescending<BotTradeItem> {
                it.purpose == BotTradePurpose.BUY &&
                    intentions[it.item.id]?.priority == WantedItemPriority.URGENT
            }.thenByDescending { bot.canUseWantedItem(it.item.id) }
                .thenByDescending { collector && BotSeasonalItems.isCollectible(it.item.id) })
    }

    /**
     * Builds candidate wanted items for normal or merchant buying.
     *
     * Normal buying uses deliberate activity, progression, and cosmetic intentions. Merchant buying quotes
     * a bounded catalogue of common and preferred stock against guide and net alchemy values. Actual offered
     * items receive a complete resale quote lazily within the merchant's advertised specialty, even when absent
     * from this catalogue. Genuine personal requirements remain independent of the account's resale specialty.
     * Merchant demand uses [Int.MAX_VALUE] to mark unrestricted quantities.
     *
     * [computeExpected] caps these candidates to available payment. Partner stock is checked during negotiation.
     *
     * @param bot The bot selecting items to buy.
     * @param priceStrategy The strategy used to calculate purchase prices.
     * @param purpose The buying purpose, either [BotTradePurpose.BUY] or [BotTradePurpose.MERCHANT_BUY].
     * @return All eligible items to buy; the trading script selects the session demand.
     * @throws IllegalStateException If a selling purpose is supplied.
     */
    private fun computeBuyItems(bot: Bot, priceStrategy: BotTradePrice, purpose: BotTradePurpose,
                                coins: Long): List<BotTradeItem> {
        val potionPurchases = BotPotionDemand.purchases(bot, priceStrategy, purpose, coins)
        val foodPurchases = BotFoodDemand.purchases(bot, priceStrategy, purpose, coins)
        if (purpose == BotTradePurpose.SELL || purpose == BotTradePurpose.MERCHANT_SELL) {
            throw IllegalStateException("Must be a valid BUY based purpose.")
        } else if (purpose == BotTradePurpose.MERCHANT_BUY) {
            val candidates = ArrayList<BotTradeItem>()
            val useful = BotTradeIntentions.purchases(bot).associateBy { it.id }
            val capital = if (BotMerchantCapital.active(bot)) BotMerchantCapital.snapshot(bot) else null
            val specialty = BotMerchantSpecialty.forBot(bot)
            val cosmetics = if (specialty == BotMerchantSpecialty.GENERAL ||
                specialty == BotMerchantSpecialty.EQUIPMENT) BotEquipmentPreferences.cosmeticIds().asSequence()
                .filter { ItemDefinition.ALL.get(it).map { definition -> definition.isTradeable && !definition.isNoted }.orElse(false) }
                .sortedWith(compareByDescending<Int> { BotEquipmentPreferences.prefers(bot, it) }
                    .thenByDescending { BotTradeSelection.popularity(it) }).take(32).toList()
            else emptyList()
            val catalogue = (marketCatalogue() + useful.keys.take(64) + cosmetics + specialty.catalogue).distinct()
            val pricing = BotMerchantValuation.snapshot(bot, includeShops = false)
            for (id in catalogue) {
                val definition = ItemDefinition.ALL.get(id).orElse(null) ?: continue
                if (id == 995 || id == 0 || definition.isNoted || !definition.isTradeable) continue
                if (PotionFamily.forId(id)?.let { BotPotionDemand.reserveDoses(bot, it) > 0 } == true &&
                    !BotTradeIntentions.hasExactSupplyDemand(bot, id)) continue
                if (BotFoodDemand.handles(bot, id)) continue
                val resale = BotMerchantSpecialty.accepts(bot, id)
                if (id !in useful && !resale) continue
                val personal = useful[id]?.let {
                    (it.target.toLong() - bot.totalItemAmount(id)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                } ?: 0
                var quantity = if (personal > 0) personal else if (resale) Int.MAX_VALUE else 0
                var quote = pricing.buy(id, BotMerchantValuation.peekGuide(id), personal > 0, priceStrategy)
                if (capital != null) quantity = capital.quantity(id, quantity, quote)
                if (personal == 0) quote = BotMerchantProceeds.ceiling(bot, id, quantity, quote)
                if (quantity <= 0 || quote < 1L) continue
                candidates += BotTradeItem(Item(id, quantity), quote, purpose, bot)
            }
            return prioritizePurchases(bot, candidates + potionPurchases + foodPurchases, useful)
        }

        // Otherwise, buy any wanted items we need to acquire.
        val intentions = BotTradeIntentions.purchases(bot)
        val wantedItems = intentions.filterNot {
            BotFoodDemand.handles(bot, it.id) ||
            PotionFamily.forId(it.id)?.let { family -> BotPotionDemand.reserveDoses(bot, family) > 0 } == true &&
                !BotTradeIntentions.hasExactSupplyDemand(bot, it.id)
        }
        if (wantedItems.isEmpty()) {
            // Bot has nothing they want to buy.
            return prioritizePurchases(bot, potionPurchases + foodPurchases, intentions.associateBy { it.id })
        } else {
            // Ownership targets describe total holdings, so buy only the current deficit.
            val candidates = ArrayList<BotTradeItem>()
            for (item in wantedItems) {
                if (item.id == 995) {
                    continue
                }
                val seasonal = BotSeasonalItems.isCollectible(item.id)
                val price = if (seasonal) BotMerchantValuation.peekGuide(bot.world, item.id)
                    else world.economy.getPrice(item.id)
                if (price > 0) {
                    val deficit = (item.target.toLong() - bot.totalItemAmount(item.id))
                        .coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                    if (deficit < 1 || !itemDef(item.id).isTradeable) continue
                    val quote = if (seasonal || BotEquipmentPreferences.isCosmetic(item.id))
                        BotMerchantValuation.cosmeticBuy(bot, item.id, price)
                    else priceStrategy.applyBuy(price).coerceAtLeast(1)
                    val limit = BotTradeIntentions.productionLimit(bot, item.id)?.maximumUnitPrice ?: Long.MAX_VALUE
                    candidates += BotTradeItem(Item(item.id, deficit),
                                               BotMarketExperience.buy(bot, item.id, quote,
                                                   if (seasonal) minOf(limit, Int.MAX_VALUE.toLong()) else limit),
                                               purpose,
                                               bot)
                }
            }
            return prioritizePurchases(bot, candidates + foodPurchases + potionPurchases.filterNot { potion ->
                candidates.any { it.item.id == potion.item.id }
            }, intentions.associateBy { it.id })
        }
    }

    /**
     * Shares a bounded popular shortlist with dedicated skilling and combat supply places across bots,
     * without creating price records. An economy dominated by old equipment samples cannot exclude supplies.
     * Arbitrary offered items receive lazy quotes in the trading script, independently of this shortlist.
     */
    private fun marketCatalogue(): List<Int> {
        val economy = world.economy
        val now = System.nanoTime()
        if (catalogueEconomy !== economy || now - catalogueUpdatedAt >= 30_000_000_000L) {
            val observed = economy.prices.values.asSequence().filter { it.price > 0 }.map { it.id }.toList()
            val supplies = WantedItemDefinition.DEFAULT.asSequence()
                .filter { BotTradeSelection.supplyPriority(it.id) > 0 }.map { it.id }.toList()
            val available = (observed + supplies).distinct().sortedWith(
                compareByDescending<Int> { BotTradeSelection.popularity(it) }.thenBy { it })
            popularCatalogue = available.filter { BotTradeSelection.supplyPriority(it) == 2 }.take(48) +
                available.filter { BotTradeSelection.supplyPriority(it) == 1 }.take(16) +
                available.filter { BotTradeSelection.supplyPriority(it) == 0 }.take(16)
            catalogueEconomy = economy
            catalogueUpdatedAt = now
        }
        return popularCatalogue
    }

    /**
     * Counts transferable bank and inventory stock, combining noted and unnoted ids and excluding dynamic items.
     *
     * @param bot The bot whose available stock is counted.
     * @param id The normalized item id to count.
     * @return The available quantity, capped to the maximum item amount.
     */
    internal fun transferableAmount(bot: Bot, id: Int): Int {
        return (bot.inventory.filterNotNull() + bot.bank.filterNotNull()).asSequence()
            .filter { !it.isDynamic && itemDef(it.id).unnotedId.orElse(it.id) == id }
            .sumOf { it.amount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Rechecks current transferable surplus, restoring goods already removed into this bot's native trade offer.
     * Equipped copies can satisfy ownership retention but never become transferable sale stock themselves.
     */
    fun saleableAmount(bot: Bot, id: Int, offered: Collection<Item> = emptyList()): Int =
        saleableAmount(bot, id, offered, BotTradeIntentions.retainedStock(bot))

    internal fun saleableMinedFireEssence(bot: Bot, id: Int, retained: Int): Int =
        saleableAmount(bot, id, emptyList(), BotTradeIntentions.retainedStock(bot), retained)

    /**
     * Applies the same current reserves to every outgoing commodity before either native trade acceptance.
     * Coins retain their independent spending policy; offered goods are counted exactly once across notes.
     */
    fun outgoingAllowed(bot: Bot, offered: Collection<Item>): Boolean = outgoingAllowed(bot, offered, null)

    internal fun outgoingAllowed(bot: Bot, offered: Collection<Item>, minedFireEssenceReserve: Int?): Boolean {
        val quantities = offered.asSequence().filter { it.id != 995 && it.amount > 0 }
            .groupBy { itemDef(it.id).unnotedId.orElse(it.id) }
        if (quantities.isEmpty()) return true
        val foodOffered = offered.filter { !it.isDynamic }.groupBy { itemDef(it.id).unnotedId.orElse(it.id) }
            .mapValues { (_, items) -> items.sumOf { it.amount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
        if (!BotFoodDemand.outgoingAllowed(bot, foodOffered)) return false
        val reserves = BotTradeIntentions.retainedStock(bot)
        val potionFamilies = offered.asSequence().filter { !it.isDynamic && it.amount > 0 }
            .mapNotNull { PotionFamily.forId(it.id) }.filter { BotPotionDemand.energyEligible(bot, it) }
            .map(BotPotionDemand::reserveKey).distinct().toList()
        for (family in potionFamilies) {
            val reserve = BotPotionDemand.reserveDoses(bot, family).toLong()
            if (reserve < 1L) continue
            val remaining = BotPotionDemand.stockDoses(bot, family)
            val onOffer = offered.asSequence().filter { !it.isDynamic && BotPotionDemand.sharesReserve(bot, family, it.id) }
                .sumOf { it.amount.toLong() * PotionFamily.forId(it.id)!!.doses(it.id) }
            if (remaining < minOf(reserve, remaining + onOffer)) return false
        }
        return quantities.all { (id, items) ->
            items.none { it.isDynamic } && items.sumOf { it.amount.toLong() } <=
                saleableAmount(bot, id, offered, reserves, minedFireEssenceReserve)
        }
    }

    private fun saleableAmount(bot: Bot, id: Int, offered: Collection<Item>, reserves: Map<Int, Int>,
                               minedFireEssenceReserve: Int? = null): Int {
        val definition = ItemDefinition.ALL.get(id).orElse(null) ?: return 0
        val base = definition.unnotedId.orElse(id)
        if (base == 995 || !definition.isTradeable) return 0
        val onOffer = offered.asSequence().filter {
            !it.isDynamic && itemDef(it.id).unnotedId.orElse(it.id) == base
        }.sumOf { it.amount.toLong() }
        val owned = bot.totalItemAmount(base).toLong() + onOffer
        val transferable = transferableAmount(bot, base).toLong() + onOffer
        val reserve = maxOf(reserves[base] ?: 0, BotSeasonalItems.reserve(bot, base),
            when {
                base == game.bot.scripts.skills.CraftRuneBotScript.PURE_ESSENCE && minedFireEssenceReserve != null ->
                    minedFireEssenceReserve
                GatheringLiquidity.isEssence(base) -> GatheringLiquidity.ESSENCE_WORKING_STOCK
                else -> 0
            })
        val potionLimit = PotionFamily.forId(base)?.let { family ->
            val wanted = BotPotionDemand.reserveDoses(bot, family).toLong()
            if (wanted <= 0L) Long.MAX_VALUE else {
                val offeredDoses = offered.filter { !it.isDynamic && BotPotionDemand.sharesReserve(bot, family, it.id) }
                    .sumOf { it.amount.toLong() * PotionFamily.forId(it.id)!!.doses(it.id) }
                val before = BotPotionDemand.stockDoses(bot, family) + offeredDoses
                (before - minOf(before, wanted)).coerceAtLeast(0L) / family.doses(base)
            }
        } ?: Long.MAX_VALUE
        val foodOffered = offered.filter { !it.isDynamic }.groupBy { itemDef(it.id).unnotedId.orElse(it.id) }
            .mapValues { (_, items) -> items.sumOf { it.amount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
        return minOf(transferable, (owned - reserve).coerceAtLeast(0L), potionLimit,
            BotFoodDemand.saleableLimit(bot, base, foodOffered), Int.MAX_VALUE.toLong()).toInt()
    }

}
