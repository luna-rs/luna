package game.bot.scripts.trading

import api.bot.isRealBot
import engine.controllers.Controllers.inWilderness

import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.trading.*
import api.bot.bank.BankFetch
import game.player.item.consume.food.Food
import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotTradeManager.tradeRequests
import api.bot.action.trading.PlayerTradeAdvertisementMarket.Opportunity
import api.bot.action.trading.PlayerTradeAdvertisementMarket.Pricing
import api.bot.action.trading.PlayerTradeAdvertisementPolicy.Profile
import api.bot.script.BotScriptData
import api.bot.script.BotScript
import api.bot.script.ProductionPlan
import api.bot.script.ZonedBotScript
import api.bot.social.BotConversations
import api.bot.social.BotFriendships
import api.bot.social.BotSocialInteractions
import api.bot.social.PlayerTradeScams
import api.bot.social.SocialBotScript
import api.bot.zone.SubZone
import api.bot.webwalk.plan.BankAccess
import api.predef.*
import api.predef.ext.*
import com.google.common.base.Stopwatch
import com.google.common.math.LongMath
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.coordinator.skill.BotProductionPlanner
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.canStartTrade
import engine.trade.tradingWith
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainer.StackPolicy
import io.luna.game.model.def.WantedItemDefinition.WantedItemPriority
import io.luna.game.model.def.WantedItemDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerContextMenuOption.TRADE
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.persistence.PlayerData
import game.bot.scripts.skills.CraftRuneBotScript.Companion.PURE_ESSENCE
import java.time.Instant
import io.luna.util.NumberUtils
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Buys wanted items or sells surplus stock at a configured marketplace.
 *
 * Each banking trip resolves fresh intentions and stable unit prices, then withdraws only transferable stock.
 * Buyers carry coins and eligible surplus payment stock; sellers carry noted sale stock when possible.
 * Bot-to-bot exchanges use the seller's asking
 * prices when they fit the buyer's limits, so both participants independently calculate the same exchange.
 * Human sellers receive carried coins for affordable tradeable goods. Human buyers may request the bot's
 * carried sale stock directly; replies to a player's buying advertisement offer only its requested commodity.
 * Scammer accounts may occasionally pause idle trading for a separately guarded misleading sale to a human.
 *
 * Negotiations apply quantity differences against explicit target baskets. Human traders receive a specific
 * warning and a response window before the bot declines. Both screens are checked against the accepted
 * basket before confirmation. This temporary script is not persisted across logout or server restart.
 *
 * @param bot The bot participating in marketplace trading.
 * @property purpose Whether the bot is buying or selling ordinary or merchant stock.
 * @property marketplace The marketplace to return to after banking.
 * @param duration The maximum remaining duration of the marketplace session.
 * @param zone The candidate zones containing the marketplace.
 * @property purchaseDeadline Optional absolute deadline for a targeted supply visit; zero keeps ordinary waits.
 * @property retryAt Optional earliest start for explicit callers; automatic retry cooldowns live on the bot.
 * @property saleTarget Optional exact commodity for a production sale; ordinary sale safeguards still apply.
 * @author lare96
 */
class TradeBotScript(bot: Bot,
                     private val purpose: BotTradePurpose,
                     private val marketplace: BotMarketplace = BotMarketplace.VARROCK,
                     duration: Duration = getPreferenceBasedDuration(bot),
                     zone: MutableList<SubZone> = mutableListOf(marketplace.activityZone),
                     private val purchaseTarget: Item? = null,
                     private val purchasePrice: Long = 0,
                     private val purchaseDeadline: Long = 0L,
                     private val tripPurchase: (() -> Boolean)? = null,
                     private val retryAt: Long = 0L,
                     private val reactiveSeller: Player? = null,
                     private val reactiveBuyer: Player? = null,
                     private val reactivePrevious: BotScript? = null,
                     private val saleTarget: Int? = null,
                     private val fundedSale: NativeProductionSaleScript.SaleData? = null,
                     private val fundedRune: ProductionPlan? = null,
                     private val suppliesOnly: Boolean = false,
                     maximumPurchaseCoins: Int? = null) :
    ZonedBotScript(bot, duration, zone), SocialBotScript {

    init {
        require(saleTarget == null || purpose == BotTradePurpose.SELL)
        require(fundedSale == null || saleTarget == fundedSale.guard.itemId && purchaseDeadline == fundedSale.deadline)
    }

    companion object {

        /**
         * Reads bounded prepared potion stock for ordinary consumer basket selection.
         * Quotes reserve nothing; travel, native inventory and both trade screens revalidate the exchange.
         */
        internal fun potionSupply(buyer: Bot, family: game.player.item.consume.potion.PotionFamily):
                List<BotPotionDemand.Basket> = BotMarketplace.entries.asSequence()
            .flatMap { it.tradingSessions().asSequence() }.filterIsInstance<TradeBotScript>().take(32)
            .filter { seller ->
                seller.bot !== buyer && !seller.buying && seller.prepared && !seller.browsing &&
                    !seller.forceBanking && !seller.negotiating && seller.bot.state == EntityState.ACTIVE &&
                    seller.bot.scriptStack.current() === seller && seller.bot.tradingWith == -1 &&
                    !seller.bot.overlays.hasWindow() && seller.marketplace.contains(seller.bot.position) &&
                    !seller.checkBlacklisted(buyer.username)
            }.flatMap { seller ->
                seller.offering.asSequence().filter { it.item.id in family.ids && it.price > 0L }.mapNotNull { quote ->
                    val physical = seller.carriedOffer.entries.filter { (id, _) ->
                        itemDef(id).unnotedId.orElse(id) == quote.item.id
                    }.sumOf { (id, amount) ->
                        minOf(amount, seller.bot.inventory.computeNonDynamicAmountForId(id)).toLong()
                    }
                    val quantity = minOf(quote.item.amount.toLong(), physical,
                        BotTradeManager.saleableAmount(seller.bot, quote.item.id).toLong()).toInt()
                    if (quantity <= 0) null else BotPotionDemand.Basket(quote.item.id, family.doses(quote.item.id),
                        quantity, quote.price)
                }
            }.toList()

        /**
         * Reads at most thirty-two prepared native sellers for the bounded personal food decision.
         * Quotes reserve nothing; native stock, payment and both acceptance screens still revalidate.
         */
        internal fun carriedSupply(buyer: Bot, ids: Set<Int>, markets: Collection<BotMarketplace> =
            BotMarketplace.entries): List<BotFoodDemand.Basket> =
            markets.asSequence().flatMap { it.tradingSessions().asSequence() }
                .filterIsInstance<TradeBotScript>().take(32).filter { seller ->
                    seller.bot !== buyer && !seller.buying && seller.prepared && !seller.browsing &&
                        !seller.forceBanking && !seller.negotiating && seller.bot.state == EntityState.ACTIVE &&
                        seller.bot.scriptStack.current() === seller && seller.bot.tradingWith == -1 &&
                        !seller.bot.overlays.hasWindow() && seller.marketplace.contains(seller.bot.position) &&
                        !seller.checkBlacklisted(buyer.username)
                }.flatMap { seller ->
                    seller.offering.asSequence().filter { it.item.id in ids && it.price > 0L }.mapNotNull { quote ->
                        val physical = seller.carriedOffer.entries.filter { (id, _) ->
                            itemDef(id).unnotedId.orElse(id) == quote.item.id
                        }.sumOf { (id, amount) ->
                            minOf(amount, seller.bot.inventory.computeNonDynamicAmountForId(id)).toLong()
                        }
                        val quantity = minOf(quote.item.amount.toLong(), physical,
                            BotTradeManager.saleableAmount(seller.bot, quote.item.id).toLong()).toInt()
                        if (quantity <= 0) null else BotFoodDemand.Basket(quote.item.id, quantity, quote.price)
                    }
                }.toList()

        /**
         * Previews one nearby player-sale visit using only coins already carried. The marketplace activates only
         * its selected buyer, leaving other listeners' activities and bank balances untouched.
         */
        internal fun playerSaleBuyer(bot: Bot, seller: Player): TradeBotScript? {
            val previous = bot.scriptStack.current()
            if (previous is TradeBotScript || !reactiveReady(bot, seller)) return null
            val script = TradeBotScript(bot,
                if (bot.preferences.isMerchant) BotTradePurpose.MERCHANT_BUY else BotTradePurpose.BUY,
                duration = 2.minutes, purchaseDeadline = System.currentTimeMillis() + 120_000L,
                reactiveSeller = seller, reactivePrevious = previous)
            if (!script.prepareReactiveFunds()) return null
            return script
        }

        /**
         * A single equipment upgrade that the bot can fund at a reachable bank.
         *
         * @author lare96
         */
        internal data class GearSaleFunding(val id: Int, val coins: Int)

        /**
         * Finds the missing cash for a disclosed upgrade before a nearby seller receives a quote.
         */
        internal fun playerGearSaleFunding(bot: Bot, seller: Player, offer: PlayerTradeAdvertisement): GearSaleFunding? {
            val id = offer.itemIds.singleOrNull() ?: return null
            if (offer.direction != PlayerTradeAdvertisement.Direction.SELL || offer.requiresInspection ||
                !BotEquipmentPreferences.reviews(bot, id) || !reactiveReady(bot, seller) ||
                !PlayerTradeAdvertisementMessages.allowsTrade(bot, seller) ||
                seller.usernameHash in bot.ignores || bot.usernameHash in seller.ignores) return null
            val current = bot.scriptStack.current()
            if (current is TradeBotScript && (current.reactivePlayer != null || current.negotiating ||
                    current.pendingPartner != null || current.activeTrade != null ||
                    !current.prepared || current.forceBanking)) return null
            if (BotGearDemand.equipmentNeed(bot, id) == null) return null
            val limit = BotGearDemand.equipmentPriceCeiling(bot, id)
            val guide = bot.world.economy.getPrice(id)
            val ask = offer.price?.let { price ->
                when (price.basis) {
                    PlayerTradeAdvertisement.PriceBasis.EACH -> price.coins
                    PlayerTradeAdvertisement.PriceBasis.TOTAL -> offer.quantity?.let { (price.coins - 1) / it + 1 }
                    PlayerTradeAdvertisement.PriceBasis.UNCLEAR -> null
                }
            } ?: guide
            val carried = bot.inventory.computeNonDynamicAmountForId(COINS)
            if (carried == 0 && bot.inventory.computeRemainingSize() < 1) return null
            val coins = ask.takeIf { it in (carried + 1L)..minOf(limit, guide) }?.toInt() ?: return null
            return GearSaleFunding(id, coins)
        }

        /**
         * Previews only requested surplus from a listener's inventory and bank. Selection and response ownership
         * precede all movement; ordinary trading trips may pause to supply stock outside their prepared basket.
         */
        internal fun playerPurchaseSeller(bot: Bot, buyer: Player,
                                          offers: List<PlayerTradeAdvertisement>): TradeBotScript? {
            val owned = offers.filter { offer ->
                if (offer.direction != PlayerTradeAdvertisement.Direction.BUY || offer.requiresInspection) false else {
                    val id = offer.itemIds.singleOrNull()
                    val definition = id?.let { ItemDefinition.ALL.get(it).orElse(null) }
                    val note = definition?.notedId?.orElse(-1) ?: -1
                    id != null && id > 0 && id != COINS && definition?.isTradeable == true &&
                            (bot.itemTracker.count(id) > 0 || note >= 0 && bot.itemTracker.count(note) > 0)
                }
            }
            if (owned.isEmpty()) return null
            val previous = bot.scriptStack.current()
            if (!reactiveReady(bot, buyer) || previous is TradeBotScript &&
                (previous.reactivePlayer != null || previous.negotiating || !previous.prepared)) return null
            if (!PlayerTradeAdvertisementMessages.allowsTrade(bot, buyer) ||
                buyer.usernameHash in bot.ignores || bot.usernameHash in buyer.ignores) return null
            val requested = owned.filter { PlayerTradeSaleStock.available(bot, it.itemIds.single()) > 0 }
            if (requested.isEmpty()) return null
            val script = TradeBotScript(bot, BotTradePurpose.SELL,
                duration = 2.minutes, purchaseDeadline = System.currentTimeMillis() + 120_000L,
                reactiveBuyer = buyer, reactivePrevious = previous)
            script.tradePrice = script.resolveTradePrice()
            return script.takeIf { it.prepareReactiveSaleStock(requested) }
        }

        /**
         * Rejects busy listeners before resolving ownership goals, item valuations or trade-screen plans.
         */
        internal fun reactiveReady(bot: Bot, seller: Player): Boolean =
            bot.isRealBot() && !seller.isRealBot() && bot.state == EntityState.ACTIVE &&
                seller.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                bot.combat.target == null && bot.reflex.activeReflex == null && !bot.inWilderness() &&
                bot.tradingWith == -1 && !bot.overlays.hasWindow() && !seller.overlays.hasWindow() &&
                !BotSocialInteractions.engaged(bot) && !BotConversations.engaged(bot) &&
                bot.walking.isEmpty && !bot.navigator.isActive &&
                bot.position.isWithinDistance(seller.position, Position.VIEWING_DISTANCE) &&
                bot.isViewableFrom(seller) && seller.isViewableFrom(bot)

        /**
         * Reads currently prepared native offers for an acquisition quote. The eventual trade still checks stock,
         * prices and counterpart availability.
         */
        internal fun preparedSaleQuotes(bot: Bot, allowed: Set<Int>): Map<Int, BotTradeItem> {
            val quotes = HashMap<Int, BotTradeItem>()
            for (market in BotMarketplace.entries) {
                for (seller in market.tradingSessions().filterIsInstance<TradeBotScript>()) {
                    if (seller.bot === bot || seller.buying || !seller.prepared ||
                        seller.bot.scriptStack.current() !== seller) continue
                    for (quote in seller.offering) {
                        val id = seller.unnotedId(quote.item.id)
                        if (id !in allowed || quote.price <= 0 || quote.item.amount <= 0 ||
                            quote.price >= (quotes[id]?.price ?: Long.MAX_VALUE)) continue
                        quotes[id] = quote
                    }
                }
            }
            return quotes
        }

        /**
         * Creates a single-item buying session only when a prepared seller has an affordable match.
         * The target is total owned stock, not an additional quantity. Normal negotiation revalidates
         * stock and payment after travel; no items or money are reserved by this scan.
         * An optional absolute deadline also bounds suspending negotiations for a temporary supply visit.
         * An optional total coin limit is debited on each settled trade.
         */
        fun buySpecific(bot: Bot, id: Int, target: Int, deadlineMillis: Long = 0L,
                        quotedUnitPrice: Long? = null, fundedRune: ProductionPlan? = null,
                        nearby: BotMarketplace? = null, maximumCoins: Int? = null,
                        tripPurchase: (() -> Boolean)? = null): TradeBotScript? {
            require(target > 0 && id != COINS)
            if (deadlineMillis > 0L && System.currentTimeMillis() >= deadlineMillis) return null
            if (BotReusableItems.isReusable(id))
                BotTradeIntentions.recordSupplies(bot, listOf(Item(id, target)), stockTarget = target)
            val limit = BotTradeIntentions.productionLimit(bot, id)
            if (fundedRune != null && (id != PURE_ESSENCE ||
                    BotTradeIntentions.fundedRunePlan(bot) !== fundedRune ||
                    !BotProductionPlanner.runeInputPurchaseAllowed(bot, fundedRune))) return null
            if (tripPurchase != null && (deadlineMillis <= 0L || !tripPurchase() ||
                    quotedUnitPrice == null || quotedUnitPrice < 1L || limit != null)) return null
            val quoted = quotedUnitPrice?.takeIf { tripPurchase != null || limit != null && it in 1L..limit.maximumUnitPrice }
            val price = quoted ?: run {
                val guide = world.economy.getPrice(id)
                if (guide <= 0) return null
                BotMarketExperience.buy(bot, id, BotTradePrice.computePriceStrategy(bot).applyBuy(guide),
                    limit?.maximumUnitPrice ?: Long.MAX_VALUE)
            }
            val budget by lazy(LazyThreadSafetyMode.NONE) {
                BotTradeManager.computeBudgetedCoinOffer(bot, BotTradePurpose.BUY, id,
                    maximumCoins ?: Int.MAX_VALUE)?.item?.amount?.toLong() ?: 0L
            }
            fun create(market: BotMarketplace) = TradeBotScript(bot, BotTradePurpose.BUY, market, 10.minutes,
                purchaseTarget = Item(id, target), purchasePrice = price, purchaseDeadline = deadlineMillis,
                tripPurchase = tripPurchase, fundedRune = fundedRune, maximumPurchaseCoins = maximumCoins)
            for (market in if (nearby == null) BotMarketplace.entries else listOf(nearby)) {
                val traders = market.tradingSessions()
                if (traders.isEmpty()) continue
                val script = create(market)
                val demand = script.specificDemand().singleOrNull() ?: return null
                if (budget < BotTradeManager.MINIMUM_OFFER_VALUE) return null
                val wantedId = script.unnotedId(demand.item.id)
                if (wantedId == COINS) return null
                val maximumAsk = minOf(demand.price.coerceAtLeast(1L), budget)
                if (traders.any {
                    it is TradeBotScript && script.availableAtMarket(it) && it.hasAffordableStock(wantedId, maximumAsk)
                }) return script
            }
            if (fundedRune != null && budget >= BotTradeManager.MINIMUM_OFFER_VALUE) {
                val guard = requireNotNull(fundedRune.saleGuard)
                val market = NativeOutputDemand.traders(bot).firstOrNull {
                    it.profitGatheringPurchase(guard.itemId)?.price?.let { price -> price >= guard.minimumPrice } == true
                }?.profitMarketplace() ?: BotMarketplace.select(bot)
                return create(market).takeIf { it.specificDemand().isNotEmpty() }
            }
            return null
        }

        /** The currency used for marketplace payments. */
        private const val COINS = 995

        /** The maximum number of offer changes permitted in one negotiation. */
        private const val MAX_NEGOTIATION_ROUNDS = 12
        private const val MAX_CUSTOMER_APPROACHES = 4
        private const val MAX_ROUTING_CHECKS = 64

        /**
         * How many tiles further a bot walks to deal with a friend.
         */
        private const val FRIEND_DETOUR = 15
        private const val ROUTING_CHECKS_PER_TICK = 8
        private const val ADVERTISEMENT_NOTICE_COLOR = "@blu@"

        /** Selects a session duration, checking loved merchanting before the broader liked preference. */
        private fun getPreferenceBasedDuration(bot: Bot): Duration {
            return when {
                bot.preferences.lovesActivity(BotActivity.MERCHANTING) -> rand(2, 4).hours
                bot.preferences.likesActivity(BotActivity.MERCHANTING) -> rand(1, 3).hours
                bot.preferences.hatesActivity(BotActivity.MERCHANTING) -> rand(30, 60).minutes
                else -> rand(45, 120).minutes
            }
        }
    }

    /** Players temporarily excluded after failed attempts, or for persistent negative feelings. */
    private val blacklist = HashMap<String, Instant>()

    /**
     * Retains only candidate order across bounded search passes, independently of incoming requests.
     */
    private var partnerSearch: BotTradePartnerSearch<Player>? = null
    private var routingTick = Long.MIN_VALUE
    private var routingChecks = 0

    /** Throttles advertisements for the current intentions. */
    private val messageTimer = Stopwatch.createUnstarted()

    /** Candidate sale stock or coin payment, using unnoted ids before withdrawal. */
    /**
     * Preserves explicitly targeted or already prepared sale stock during another activity's alchemy.
     */
    internal fun protectsAlchemyStock(id: Int): Boolean = saleTarget == id ||
        offering.any { unnotedId(it.item.id) == id }

    private var offering = emptyList<BotTradeItem>()

    /** Wanted quantities or expected sale value resolved for the current banking trip. */
    private var expected = emptyList<BotTradeItem>()

    /** Actual carried ids and quantities available for this trip, including bank notes. */
    private var carriedOffer = emptyMap<Int, Int>()

    internal var remainingPurchaseCoins = maximumPurchaseCoins
        private set

    /** Whether banking and marketplace travel have finished and requests may be processed. */
    private var prepared = false

    /**
     * Exposes only this active finite personal purchase, preserving its existing deadline and native purse guards.
     */
    internal fun merchantPurchaseTarget(): Item? = purchaseTarget?.takeIf {
        bot.scriptStack.current() === this && it.amount > 0 && !purchaseExpired()
    }

    /**
     * Reads one still-funded personal purchase without changing the prepared trade or its payment.
     */
    internal fun profitGatheringPurchase(id: Int): BotTradeItem? {
        if (purchaseExpired() || purpose != BotTradePurpose.BUY || bot.preferences.isMerchant || !prepared || forceBanking ||
            negotiating || pendingPartner != null || activeTrade != null || reactivePlayer != null ||
            bot.scriptStack.current() !== this || !marketplace.contains(bot.position)) return null
        var coins = minOf(carriedOffer[COINS] ?: 0,
            bot.inventory.computeNonDynamicAmountForId(COINS)).toLong()
        for (quote in expected) {
            if (quote.price <= 0L) continue
            val output = unnotedId(quote.item.id)
            val wanted = BotTradeBuyingPolicy.demand(bot, output) ?: continue
            val missing = (wanted.target().toLong() - ProfitGatheringDemand.owned(bot, output)).coerceAtLeast(0L)
            val amount = minOf(quote.item.amount.toLong(), missing, coins / quote.price).toInt()
            coins -= amount.toLong() * quote.price
            if (output == id) return if (amount > 0)
                BotTradeItem(Item(id, amount), quote.price, purpose, bot) else null
        }
        return null
    }

    internal fun fundedEssencePurchase(): BotTradeItem? {
        val plan = fundedRune ?: return null
        if (BotTradeIntentions.fundedRunePlan(bot) !== plan) return null
        val quote = profitGatheringPurchase(PURE_ESSENCE) ?: return null
        return quote.takeIf { BotProductionPlanner.runeInputPurchaseAllowed(bot, plan) }
    }

    /**
     * Exposes an actual currently funded commodity from this finite prepared buying visit.
     */
    internal fun nativeProfitBid(): BotTradeItem? {
        val id = expected.firstOrNull()?.item?.id?.let(::unnotedId) ?: return null
        return profitGatheringPurchase(id)
    }

    /**
     * Counts physical advertised competition without assuming an unprepared bank stack is for sale.
     */
    internal fun profitGatheringSupply(id: Int): BotTradeItem? {
        if (fundedSale?.advertiseStock == false || buying || !prepared || forceBanking || bot.scriptStack.current() !== this ||
            !marketplace.contains(bot.position)) return null
        val quote = offering.firstOrNull { unnotedId(it.item.id) == id && it.price > 0L } ?: return null
        val amount = carriedOffer.filterKeys { unnotedId(it) == id }.entries.sumOf { (heldId, amount) ->
            minOf(amount, bot.inventory.computeNonDynamicAmountForId(heldId))
        }
        val available = minOf(amount, quote.item.amount, fundedSale?.remaining ?: Int.MAX_VALUE)
        return if (available > 0) BotTradeItem(Item(id, available), quote.price, purpose, bot) else null
    }

    /**
     * Affinity supplies occasional local advertising hints; neutral bots retain their usual stock selection.
     */
    private val scanAdvertisedGoods = BotMarketPreference.shouldScan(bot)

    /**
     * Retains both deadlines across banking and pauses; only useful native transfers renew the idle allowance.
     */
    private val visitBudget = BotTradeVisitBudget(
        (if (bot.preferences.isMerchant || purpose == BotTradePurpose.MERCHANT_BUY ||
            purpose == BotTradePurpose.MERCHANT_SELL) 20.minutes else 10.minutes).inWholeMilliseconds,
        duration.inWholeMilliseconds.coerceAtLeast(1L))

    private val ordinaryVisit: Boolean
        get() = purchaseTarget == null && reactivePlayer == null && fundedSale == null

    internal fun profitMarketplace(): BotMarketplace = marketplace

    private val marketExperience = BotMarketExperience.Visit()
    private var completedExposure: BotMarketExperience.Failure? = null
    private var nextExperienceSample = 0L
    private val productionQuotedIds = hashSetOf<Int>()
    private val foodQuoteIdentities = hashMapOf<Int, String>()
    private val productionQuoteExpiries = hashMapOf<Int, Long>()
    private val productionQuoteOwners = hashMapOf<Int, Any>()

    /** The offer stage owned by this script, retained for cancellation cleanup. */
    private var activeTrade: BotTradeOfferStage? = null

    /**
     * Includes the outstanding request and approach before an offer screen exists.
     */
    private var negotiating = false
    private var nextScamConsideration = System.currentTimeMillis() + (30_000L..90_000L).random()
    private var consideringPlayerScam = false
    private var playerScamActive = false

    /**
     * Identifies an unanswered bot approach that may yield to a matching human advertisement.
     */
    private var pendingPartner: Player? = null
    private var advertisementTrade: Opportunity? = null

    /**
     * Personality and browsing mood stay fixed for this marketplace visit, including banking and resume.
     */
    private val advertisementProfile by lazy(LazyThreadSafetyMode.NONE) {
        Profile(bot.personality.intelligence, bot.personality.kindness, bot.personality.confidence,
            bot.personality.social, bot.preferences.activities[BotActivity.MERCHANTING] ?: 0.5,
            bot.preferences.isMerchant || purpose == BotTradePurpose.MERCHANT_BUY ||
                    purpose == BotTradePurpose.MERCHANT_SELL, bot.emotions.isFeeling(EmotionType.GREEDY))
    }
    private val curiousVisit by lazy(LazyThreadSafetyMode.NONE) {
        PlayerTradeAdvertisementPolicy.curious(advertisementProfile, rand().nextDouble())
    }

    /**
     * A claimed one-shot player sale, held while the interrupted activity completes its cancellation cleanup.
     */
    private var reactiveOpportunity: Opportunity? = null

    /**
     * Bank stock is prospective until the selected seller has physically fetched it and returned.
     */
    private var reactiveSalePreparing = reactiveBuyer != null
    private val reactiveCarriedReserves = HashMap<Int, Map<Int, Int>>()
    private val reactivePurchaseOrigin = reactiveBuyer?.position
    private val reactivePlayer: Player?
        get() = reactiveSeller ?: reactiveBuyer

    /**
     * Advertisements keep their wording and formatting until the advertised item or its price changes.
     */
    private val autotyper = BotTradeAutotyper()

    /**
     * Concrete needs captured with this trip's quotes, reused for truthful speech and merchant barter bids.
     */
    private var actionableWants = emptyMap<Int, WantedItemDefinition>()

    /**
     * Cosmetic temptations are quoted lazily, once per banking trip, without becoming unsolicited shopping ads.
     */
    private val cosmeticQuotes = HashMap<Int, BotTradeItem>()

    /**
     * Stable bids for surplus stock offered by players during this banking trip.
     */
    private val playerSurplusBids = HashMap<Int, Long>()

    /**
     * Unlisted merchant purchases receive the same stable, discounted treatment as prepared buying quotes.
     */
    private val merchantQuotes = HashMap<Int, BotTradeItem>()

    /**
     * Merchant barter bids are stable for the same prepared stock, including independent bot-side planning.
     */
    private val barterPrices = HashMap<Int, Long>()

    /**
     * Personal purchases retain the trip's normal buying strategy independently of resale bids.
     */
    private var tradePrice = BotTradePrice.EXACT
    private val wantedBarterPrices = HashMap<Int, Long>()

    /**
     * Lazily captures accessible resale channels once for incoming stock, outside the bounded initial catalogue.
     */
    private var merchantValuation: BotMerchantValuation.Quotes? = null

    /**
     * A full market retries elsewhere instead of sending an otherwise prepared trader to a shop.
     */
    private var capacityBlocked = false

    /** Whether this visit attempted a market when no advertising spot was available anywhere. */
    private var marketOverflow = false

    /**
     * Customers of existing advertisers need no trading lease and never advertise their own stock.
     */
    private var browsing = false
    private var browsingMarket: BotMarketplace? = null
    private var browseAttempts = 0
    private var nextFundedApproachAt = 0L

    /** The advertisement interval selected for the current intentions, in seconds. */
    private var messageCooldown = 0

    /** The bank withdrawal mode to restore when the session finishes or pauses. */
    private var previousBankMode: Int? = null

    /** Whether this purpose acquires wanted items in exchange for coins or surplus payment stock. */
    private val buying: Boolean
        get() = purpose == BotTradePurpose.BUY || purpose == BotTradePurpose.MERCHANT_BUY

    /**
     * Merchant accounts also use merchant batches when selling ordinary surplus.
     */
    private val merchantSelling: Boolean
        get() = purpose == BotTradePurpose.MERCHANT_SELL ||
            purpose == BotTradePurpose.SELL && saleTarget == null && bot.preferences.isMerchant

    override suspend fun onInit(resumed: Boolean): Boolean {
        marketOverflow = false
        if (duration <= Duration.ZERO) return false
        val customer = reactivePlayer
        if (customer != null) {
            if (reactivePrevious?.isPassive() == false &&
                !waitFor(2.seconds) { reactivePrevious.isPassive() }) return false
            val opportunity = reactiveOpportunity ?: return false
            if (!reactiveReady(bot, customer) || purchaseExpired() || reactiveBuyer != null &&
                opportunity.response?.let(opportunity.market.registry::owns) != true) return false
            bot.actions.interruptWeak()
            BotSocialInteractions.cancel(bot)
            BotConversations.cancel(bot)
            bot.speechStack.suppressGeneral(this)
            if (reactiveBuyer != null) {
                PlayerTradeSaleStock.refresh(bot)
                return prepareReactiveSaleStock(listOf(opportunity.offer))
            }
            return prepareReactiveFunds()
        }
        if (ordinaryVisit) {
            if (!resumed && !BotMarketCooldown.ready(bot, purpose)) {
                capacityBlocked = true
                return false
            }
            visitBudget.start(System.currentTimeMillis())
            if (visitBudget.expired(System.currentTimeMillis())) {
                endSession("Marketplace visit expired.")
                return false
            }
        }
        val now = System.currentTimeMillis()
        val requestedWait = retryAt - now
        if (requestedWait > 0L) {
            visitBudget.start(now)
            val allowance = minOf(visitBudget.maximumRemaining(now),
                if (purchaseDeadline > 0L) purchaseDeadline - now else Long.MAX_VALUE)
            if (allowance <= 0L || withTimeoutOrNull(allowance) {
                    delay(requestedWait.milliseconds)
                    true
                } != true) {
                endSession("Requested marketplace start exceeded the visit deadline.")
                return false
            }
        }
        if (!awaitActionSafety()) return false
        if (purchaseExpired()) {
            endSession("Specific purchase deadline expired.")
            return false
        }
        partnerSearch = null
        BotSocialInteractions.cancel(bot)
        BotConversations.cancel(bot)
        prepared = false
        browsing = false
        browsingMarket = null
        browseAttempts = 0
        if (reserveTradingSpot() == null) {
            if (BotMarketplace.entries.any { it.hasAvailableTradingSpot(bot) }) {
                bot.log("Marketplace is full; another market has trading space.")
                return false
            }
            browsing = true
            marketOverflow = true
            capacityBlocked = false
        }
        for ((name, feeling) in bot.preferences.playerFeelings) {
            if (feeling < 0.25) addBlacklisted(name, 365.days)
        }
        if (!computeOfferAndExpected()) return false
        // Overflow customers retain the existing fallback only when no advertising space remains anywhere.
        if (browsing) {
            val partners = withinVisitDeadline { listOfNotNull(findBrowsePartner(prospectiveStock())) } ?: return false
            if (partners.isEmpty()) {
                deferTrading("All marketplaces are full and no existing offer matches.", capacity = true)
                return false
            }
        }
        previousBankMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
        bot.speechStack.suppressGeneral(this)
        // Zoned scripts skip initial banking on resume; explicitly prepare again in that case.
        if (resumed) bankToPrepare("setting up again after resuming") else cancelBankTrip()
        return true
    }

    override suspend fun equipment(): BotGearLocator? = null

    override suspend fun awaitActionSafety(safety: ActionSafety): Boolean {
        if (purchaseExpired() || ordinaryVisit && visitBudget.expired(System.currentTimeMillis())) {
            endSession("Marketplace visit expired.")
            return false
        }
        if (safety.allows(bot)) return super.awaitActionSafety(safety)
        return withinVisitDeadline { super.awaitActionSafety(safety) } ?: false
    }

    /**
     * Binds an already selected response before pausing the previous activity. A rejected preview sends no request
     * and changes no script state. The game thread owns selection, claim and activation without suspension.
     */
    internal fun beginPlayerSale(opportunity: Opportunity): Boolean {
        val seller = reactiveSeller ?: return false
        if (opportunity.script !== this || opportunity.entry.player !== seller || opportunity.response == null ||
            reactiveOpportunity != null || bot.scriptStack.current() !== reactivePrevious ||
            !reactiveReady(bot, seller)) return false
        val current = advertisementCandidate(opportunity.market, opportunity.entry, opportunity.offer) ?: return false
        opportunity.plan = current.plan
        reactiveOpportunity = opportunity
        bot.scriptStack.pushHead(this)
        return bot.scriptStack.current() === this
    }

    /**
     * Claims one requested commodity before interrupting an activity or travelling to retrieve its surplus.
     */
    internal fun beginPlayerPurchase(opportunity: Opportunity): Boolean {
        val buyer = reactiveBuyer ?: return false
        if (opportunity.script !== this || opportunity.entry.player !== buyer || opportunity.response == null ||
            opportunity.offer.direction != PlayerTradeAdvertisement.Direction.BUY || reactiveOpportunity != null ||
            bot.scriptStack.current() !== reactivePrevious || !reactiveReady(bot, buyer) ||
            !opportunity.market.registry.isCurrent(opportunity.response!!)) return false
        PlayerTradeSaleStock.refresh(bot)
        if (!prepareReactiveSaleStock(listOf(opportunity.offer))) return false
        val current = advertisementCandidate(opportunity.market, opportunity.entry, opportunity.offer) ?: return false
        opportunity.plan = current.plan
        reactiveOpportunity = opportunity
        bot.scriptStack.pushHead(this)
        return bot.scriptStack.current() === this
    }

    /**
     * Resolves a bounded requested basket without applying ordinary merchant batch or popularity filters.
     * Prospective bank quantities can participate in selection but never enter a native offer screen.
     */
    private fun prepareReactiveSaleStock(offers: List<PlayerTradeAdvertisement>): Boolean {
        val quotes = ArrayList<BotTradeItem>()
        val stock = linkedMapOf<Int, Int>()
        for (offer in offers.distinctBy { it.itemIds }) {
            val id = offer.itemIds.singleOrNull() ?: continue
            val available = PlayerTradeSaleStock.available(bot, id)
            if (!BotTradeManager.hasNativeSaleStock(bot, id, available)) continue
            val amount = minOf(available, offer.quantity ?: Int.MAX_VALUE)
            if (amount <= 0) continue
            var reserve = PlayerTradeSaleStock.carriedReserve(bot, id)
            reactiveCarriedReserves[id] = PlayerTradeSaleStock.physical(bot, id).mapNotNull { (physicalId, held) ->
                val count = minOf(reserve, held)
                reserve -= count
                if (count > 0) physicalId to count else null
            }.toMap()
            if (reactiveSaleStock(id).isEmpty() && bot.inventory.computeRemainingSize() <= 1) continue
            val price = offering.firstOrNull { it.item.id == id }?.price ?: run {
                val guide = BotMerchantValuation.peekGuide(id)
                if (merchantSelling) merchantPriceSnapshot().sell(id, guide, tradePrice)
                else BotMarketExperience.sell(bot, id, tradePrice.applySell(guide))
            }
            if (price <= 0) continue
            quotes += BotTradeItem(Item(id, amount), price, purpose, bot)
            var remaining = amount
            for ((physicalId, held) in reactiveSaleStock(id, includeBank = true)) {
                val count = minOf(remaining, held)
                if (count > 0) stock[physicalId] = count
                remaining -= count
            }
        }
        offering = quotes
        carriedOffer = stock
        expected = emptyList()
        prepared = stock.isNotEmpty()
        cancelBankTrip()
        return prepared
    }

    /**
     * Keeps the activity's original carried reserve in place even when an equivalent copy is banked.
     * Newly fetched surplus does not replace a tool or supply stack needed when the parent resumes.
     */
    private fun reactiveSaleStock(id: Int, includeBank: Boolean = false): Map<Int, Int> =
        PlayerTradeSaleStock.physical(bot, id, includeBank).mapNotNull { (physicalId, held) ->
            val amount = (held - (reactiveCarriedReserves[id]?.get(physicalId) ?: 0)).coerceAtLeast(0)
            if (amount > 0) physicalId to amount else null
        }.toMap()

    /**
     * Fetches only missing goods, preserving the paused activity's tools and inventory. A returned physical
     * opportunity replaces the preview while retaining its claim and stable price. Every suspended step rechecks
     * the buyer's session, original neighbourhood, advertisement and the seller's current surplus.
     */
    private suspend fun preparePlayerPurchaseStock(context: Opportunity): Opportunity? {
        val buyer = reactiveBuyer ?: return null
        val id = context.offer.itemIds.singleOrNull() ?: return null
        fun current(): Boolean = playerPurchaseCurrent(context)
        if (!current()) return null
        PlayerTradeSaleStock.refresh(bot)
        val available = PlayerTradeSaleStock.available(bot, id)
        if (!BotTradeManager.hasNativeSaleStock(bot, id, available)) return null
        val desired = minOf(available, context.plan?.quantity ?: 0,
            context.entry.remainingQuantity(context.offer) ?: Int.MAX_VALUE)
        if (desired <= 0) return null
        val carried = reactiveSaleStock(id).values.sumOf { it.toLong() }
        if (carried < desired) {
            if (bot.inventory.computeRemainingSize() <= 1) return null
            val banks = PlayerTradeArea.fetchBanks(buyer)
            if (banks.isEmpty()) return null
            val name = itemName(id)
            if (!PlayerTradeAdvertisementMessages.counteroffer(bot, buyer, "I'll fetch $name from my bank.")) return null
            var fetched: BankFetch.Result = BankFetch.Result.NoBank
            for (bank in banks) {
                fetched = BankFetch.visit(bot, BankFetch.Route.At(local = true) { bank }, restoreNoteMode = true,
                                          allowed = ::current) {
                    PlayerTradeSaleStock.refresh(bot)
                    // Bank.withdraw selects by id, so a mixed stack could hand over dynamic instances.
                    if (bot.bank.any { it != null && it.id == id && it.isDynamic }) {
                        return@visit BankFetch.Result.Fetched
                    }
                    val safe = minOf(desired, PlayerTradeSaleStock.available(bot, id))
                    val missing = (safe.toLong() - reactiveSaleStock(id).values.sumOf { it.toLong() })
                        .coerceAtLeast(0).toInt()
                    val definition = itemDef(id)
                    val capacity = if (definition.isStackable || definition.notedId.isPresent)
                        if (bot.inventory.computeRemainingSize() > 1 ||
                            bot.inventory.computeAmountForId(definition.notedId.orElse(id)) > 0) Int.MAX_VALUE else 0
                    else (bot.inventory.computeRemainingSize() - 1).coerceAtLeast(0)
                    val amount = minOf(missing, bot.bank.computeAmountForId(id), capacity)
                    // Banks hold no notes, so the unnoted id is withdrawn, as notes when it has them.
                    handler.banking.clickBankingMode(true)
                    if (amount <= 0 || handler.banking.withdraw(Item(id, amount), ::current)) BankFetch.Result.Fetched
                    else BankFetch.Result.NotBanked(listOf(Item(id, amount)))
                }
                if (fetched != BankFetch.Result.NoBank) break
            }
            // The visit puts the note mode back itself; a reactive fetch has always cleared the saved mode.
            previousBankMode = null
            if (!fetched.fetched || !current()) return null
            if (!current() || !handler.interactions.approachLocally(buyer,
                    handler.interactions.interactionPolicy(TRADE.index, buyer)) || !current()) return null
        }
        if (!buyer.canStartTrade() &&
            (!waitFor(15.seconds) { !current() || buyer.canStartTrade() } || !current())) return null
        PlayerTradeSaleStock.refresh(bot)
        val remainingStock = PlayerTradeSaleStock.available(bot, id)
        if (!BotTradeManager.hasNativeSaleStock(bot, id, remainingStock)) return null
        val amount = minOf(desired, remainingStock)
        val quote = context.pricing ?: return null
        offering = listOf(BotTradeItem(Item(id, amount), quote.maximumUnitPrice, purpose, bot))
        var remaining = amount
        carriedOffer = reactiveSaleStock(id).mapNotNull { (physicalId, held) ->
            val count = minOf(remaining, held)
            remaining -= count
            if (count > 0) physicalId to count else null
        }.toMap()
        reactiveSalePreparing = false
        prepared = carriedOffer.isNotEmpty()
        val physical = advertisementCandidate(context.market, context.entry, context.offer,
            remembered = PlayerTradeAdvertisementMarket.Remembered(context.entry, context.offer, quote,
                context.counterSent)) ?: return null
        physical.response = context.response
        physical.communicated = context.communicated
        reactiveOpportunity = physical
        return physical
    }

    private fun playerPurchaseCurrent(context: Opportunity): Boolean {
        val buyer = reactiveBuyer ?: return false
        val origin = reactivePurchaseOrigin ?: return false
        return !purchaseExpired() && context.response?.let(context.market.registry::owns) == true &&
                bot.scriptStack.current() === this && bot.state == EntityState.ACTIVE && bot.isAlive &&
                !bot.isLocked && bot.combat.target == null && bot.reflex.activeReflex == null &&
                !bot.inWilderness() && buyer.state == EntityState.ACTIVE && buyer.isAlive &&
                world.getPlayer(buyer.usernameHash).orElse(null) === buyer && !buyer.inWilderness() &&
                buyer.position.isWithinDistance(origin, Position.VIEWING_DISTANCE) &&
                context.market.allowsTradeAt(buyer) &&
                buyer.usernameHash !in bot.ignores && bot.usernameHash !in buyer.ignores &&
                PlayerTradeAdvertisementMessages.allowsTrade(bot, buyer)
    }

    private fun closePurchaseBank() {
        previousBankMode?.let { mode ->
            bot.varpManager.setValue(PersistentVarp.WITHDRAW_AS_NOTE, mode)
            if (reactiveBuyer != null && bot.bank.isOpen) bot.overlays.closeWindows(false)
        }
        previousBankMode = null
    }

    /**
     * Prepares a nearby player's sale using the coins already in the listener's inventory.
     */
    private fun prepareReactiveFunds(): Boolean {
        if (playerCoins() == 0) return false
        tradePrice = resolveTradePrice()
        prepared = true
        cancelBankTrip()
        return true
    }

    override suspend fun onBankOpen(initial: Boolean) {
        withinVisitDeadline { prepareTradeInventory() }
    }

    private suspend fun prepareTradeInventory() {
        partnerSearch = null
        prepared = false
        if (!computeOfferAndExpected()) return
        handler.banking.clickBankingMode(true)
        val stackLimit = if (merchantSelling) Luna.settings().bots().merchantSaleStackLimit() else Int.MAX_VALUE
        val reservedSlots = if (buying) 1 else 2
        for (entry in offering) {
            if (bot.inventory.computeRemainingSize() <= reservedSlots || bot.inventory.size() >= stackLimit) break
            val id = entry.item.id
            // Bank.withdraw selects by id. Skip mixed stacks as well to avoid withdrawing dynamic instances.
            if (bot.bank.any { it != null && it.id == id && it.isDynamic }) continue
            val definition = itemDef(id)
            val capacity = if (definition.isStackable || definition.notedId.isPresent) Int.MAX_VALUE
            else (bot.inventory.computeRemainingSize() - reservedSlots).coerceAtLeast(0)
            val transferable = minOf(entry.item.amount, bot.bank.computeAmountForId(id), capacity)
            if (transferable > 0) handler.banking.withdraw(Item(id, transferable))
        }
        if (!refreshCarriedStock()) {
            endSession("No useful trade stock could be prepared from the bank.")
            return
        }
        if (fundedSale == null && bot.bank.isOpen && bot.isRealBot()) preparePlayerCash()
        bot.overlays.closeWindows()
        if (browsing) {
            prepared = true
            cancelBankTrip()
            return
        }
        val tile = reserveTradingSpot()
        if (tile == null) {
            deferTrading("The trading position became unavailable during banking.")
            return
        }
        prepared = handler.webWalkTo(marketplace.parent) &&
                handler.webWalkTo(tile, fallback = false) && bot.position == tile
        if (!prepared) endSession("Could not return to an available marketplace tile.")
    }

    /**
     * Brings physical coins from an already open bank for native player trades.
     */
    private suspend fun preparePlayerCash() {
        if (bot.bank.any { it != null && it.id == COINS && it.isDynamic }) return
        val held = bot.inventory.computeAmountForId(COINS)
        val withdraw = minOf(bot.bank.computeAmountForId(COINS), Int.MAX_VALUE - held)
        if (withdraw > 0 && (held > 0 || bot.inventory.computeRemainingSize() > 1)) {
            handler.banking.withdraw(Item(COINS, withdraw))
        }
    }

    /**
     * Refreshes tradeable carried stock and affordable wants without requiring another bank visit.
     */
    private fun refreshCarriedStock(): Boolean {
        val limits = quantities(offering.map { it.item }, true).toMutableMap()
        val stock = linkedMapOf<Int, Int>()
        for (item in bot.inventory.filterNotNull()) {
            if (item.isDynamic || !item.itemDef.isTradeable) continue
            val id = unnotedId(item.id)
            val amount = minOf(item.amount, limits[id] ?: 0)
            if (amount > 0) {
                stock[item.id] = (stock[item.id] ?: 0) + amount
                limits[id] = limits.getValue(id) - amount
            }
        }
        carriedOffer = if (buying) stock else nativeSaleStock(stock)
        if (buying) {
            val carried = quantities(stock.toItems(), true)
            expected = BotTradeManager.affordablePurchases(expected, offering.mapNotNull { quote ->
                val amount = carried[quote.item.id] ?: return@mapNotNull null
                BotTradeItem(Item(quote.item.id, amount), quote.price, quote.purpose, bot)
            })
            if (expected.isEmpty()) {
                return false
            }
        }
        return carriedOffer.isNotEmpty()
    }

    override suspend fun finish() {
        completedExposure = completedExposure ?: completedMarketExposure()
        partnerSearch = null
        BotSocialInteractions.cancel(bot)
        BotConversations.cancel(bot)
        prepared = false
        marketplace.releaseTradingSpot(this)
        browsingMarket = null
        activeTrade?.decline()
        activeTrade = null
        cancelAdvertisementTrade()
        reactiveOpportunity?.let { it.market.release(it) }
        reactiveOpportunity = null
        bot.tradingWith = -1
        closePurchaseBank()
        bot.speechStack.releaseGeneral(this)
    }

    override suspend fun completed() {
        if (reactivePlayer != null) return
        completedExposure?.let { BotMarketExperience.unsuccessful(bot, it) }
        completedExposure = null
        if (ordinaryVisit) BotMarketCooldown.defer(bot, purpose)
        if (suppliesOnly) return
        if (capacityBlocked) {
            storeOverflow()?.let { bot.scriptStack.push(it) }
            return
        }
        if (saleTarget != null) {
            storeOverflow()?.let { bot.scriptStack.push(it) }
            return
        }
        if (purchaseTarget == null && !bot.preferences.isMerchant) {
            if (buying) bot.scriptStack.push(BuyFromStoreBotScript(bot))
            else if (bot.personality.isDumb || BotStoreSales.isDesperate(bot))
                bot.scriptStack.push(SellToStoreBotScript(bot, afterMarketAttempt = true))
            else storeOverflow()?.let { bot.scriptStack.push(it) }
        }
    }

    /**
     * Offers shop selling only after an overflow visit has tried matching existing marketplace advertisers.
     */
    private fun storeOverflow(): SellToStoreBotScript? {
        if (!marketOverflow || buying || bot.preferences.isMerchant || fundedSale != null) return null
        return SellToStoreBotScript(bot, saleTarget, afterMarketAttempt = true).takeIf { it.saleCandidates().isNotEmpty() }
    }

    override suspend fun executeInZone(): Boolean = executeTradeInZone()

    override fun canSocialize(): Boolean = consideringPlayerScam && canAttemptPlayerScam()

    /**
     * Tests idle scammer availability; social recruitment is exposed only during its own player-scam consideration.
     */
    internal fun canAttemptPlayerScam(): Boolean = bot.preferences.isScammer && waitingForTrade()

    /**
     * A low-intelligence trader can hear a lure pitch during a quiet gap at the matching marketplace.
     * Incoming requests keep priority throughout the pitch.
     */
    internal fun canHearLureAt(market: BotMarketplace): Boolean =
        marketplace == market && !playerScamActive &&
            (purpose == BotTradePurpose.BUY || purpose == BotTradePurpose.SELL) &&
            bot.personality.isDumb && !bot.preferences.isMerchant && waitingForTrade() &&
            !visitBudget.expired(System.currentTimeMillis())

    private fun waitingForTrade(): Boolean = ordinaryVisit && !browsing && prepared && !forceBanking &&
        !negotiating && pendingPartner == null &&
        activeTrade == null && advertisementTrade == null && !reactiveSalePreparing &&
        marketplace.tradingSpot(this) == bot.position && bot.tradingWith == -1 && !bot.overlays.hasWindow() &&
        bot.walking.isEmpty && !bot.navigator.isActive && !bot.tradeRequests.hasRequest { true }

    override suspend fun beforeZoneWork(): Boolean {
        if (ordinaryVisit && visitBudget.expired(System.currentTimeMillis())) {
            endSession("Marketplace visit stopped after its idle or overall deadline.")
            return true
        }
        if (BotSocialInteractions.participate(bot)) {
            if (!BotSocialInteractions.engaged(bot)) refreshSocialStock()
            return true
        }
        if (playerScamActive) refreshSocialStock()
        if (BotConversations.engaged(bot)) {
            BotConversations.tick(bot)
            return true
        }
        if (reactiveBuyer != null) {
            try {
                val opportunity = reactiveOpportunity
                if (opportunity != null) {
                    val physical = withinVisitDeadline { preparePlayerPurchaseStock(opportunity) }
                    if (physical != null) attemptTrade(reactiveBuyer, physical)
                }
            } finally {
                endSession("Nearby player-purchase visit completed.")
            }
            return true
        }
        if (reactiveSeller != null) {
            try {
                val opportunity = reactiveOpportunity
                if (opportunity != null && opportunity.response?.let(opportunity.market.registry::isCurrent) == true &&
                    advertisementReady(reactiveSeller)) {
                    attemptTrade(reactiveSeller, opportunity)
                }
            } finally {
                endSession("Nearby player-sale visit completed.")
            }
            return true
        }
        if (!browsing) return false
        if (prepared && tryPlayerTrade()) {
            if (!prepared || forceBanking) deferTrading("Customer exchange completed.")
            return true
        }
        withinVisitDeadline {
            if (!prepared) {
                deferTrading("No stock remains prepared for this customer visit.")
                return@withinVisitDeadline
            }
            val stock = carriedOffer.mapValues { (id, amount) -> minOf(amount, bot.inventory.computeAmountForId(id)) }
                .filterValues { it > 0 }
            val partner = findBrowsePartner(stock)
            if (partner == null) {
                deferTrading("No matching advertised offers remain at any marketplace.")
                return@withinVisitDeadline
            }
            if (browseAttempts++ >= MAX_CUSTOMER_APPROACHES) {
                deferTrading("The available advertisers could not complete a customer trade.")
                return@withinVisitDeadline
            }
            browsingMarket = partner.marketplace
            val tile = approachTile(partner, Position.VIEWING_DISTANCE)
            if (tile == null || !handler.webWalkTo(partner.marketplace.parent) ||
                !handler.webWalkTo(tile, fallback = false)) {
                addBlacklisted(partner.bot.username, 5.minutes)
                return@withinVisitDeadline
            }
            carriedOffer = carriedOffer.mapValues { (id, amount) -> minOf(amount, bot.inventory.computeAmountForId(id)) }
                .filterValues { it > 0 }
            val available = partner.carriedOffer.mapValues { (id, amount) ->
                minOf(amount, partner.bot.inventory.computeAmountForId(id))
            }.filterValues { it > 0 }
            if (availableAtMarket(partner) && planExchange(partner, carriedOffer, available) != null &&
                canTradeWith(partner.bot) && bot.isViewableFrom(partner.bot)) {
                if (ordinaryVisit) visitBudget.ready(System.currentTimeMillis())
                attemptTrade(partner.bot)
                if (!prepared || forceBanking) deferTrading("Customer exchange completed.")
            } else addBlacklisted(partner.bot.username, 5.seconds)
        }
        return true
    }

    private suspend fun executeTradeInZone(): Boolean {
        if (ordinaryVisit && prepared) visitBudget.ready(System.currentTimeMillis())
        sampleMarketExperience()
        if (!prepared) {
            bankToPrepare("not ready to trade")
            return true
        }
        if (considerPlayerScam()) return true
        if (!tryPlayerTrade()) {
            val incoming = bot.tradeRequests.pollBotRequests { canAcceptRequest(it) }
            val search = partnerSearch ?: BotTradePartnerSearch<Player>(world.currentTick).also { partnerSearch = it }
            val other = incoming ?: search.find(world.currentTick, candidates = {
                blacklist.entries.removeIf { !it.value.isAfter(Instant.now()) }
                world.locator.findPlayers(bot, Position.VIEWING_DISTANCE * 2) {
                    it.isRealBot() && bot.isViewableFrom(it)
                }.toList()
            }, eligible = {
                it.isRealBot() && bot.isViewableFrom(it) && eligibleTradePartner(it)
            }, matches = {
                // Eligibility and planning run together on the game thread without suspending.
                val partner = (it as Bot).scriptStack.current() as TradeBotScript
                canInitiateWith(partner) && botExchange(partner) != null
            })
            if (other != null) {
                attemptTrade(other)
                if (prepared && !forceBanking) tryPlayerTrade()
            } else approachMarketPartner()
        }
        if (prepared && !forceBanking) {
            sendMessage()
        }
        return true
    }

    /**
     * Approaches a compatible, prepared trader elsewhere in the market on a targeted supply visit.
     */
    private suspend fun approachMarketPartner() {
        if (fundedSale?.waitForBuyer != true && purchaseTarget == null && !suppliesOnly) return
        if (browseAttempts >= MAX_CUSTOMER_APPROACHES ||
            purchaseExpired() || bot.overlays.hasWindow() || hasHumanRequest() ||
            PlayerTradeAdvertisementMarket.live.hasPriority(this)) return
        val now = System.currentTimeMillis()
        if (now < nextFundedApproachAt) return
        nextFundedApproachAt = now + 5_000L
        withinVisitDeadline {
            val partner = findBrowsePartner(carriedOffer, outsideView = true) ?: return@withinVisitDeadline
            val tile = if (fundedSale?.waitForBuyer == true) approachTile(partner, Position.VIEWING_DISTANCE / 2) else {
                val free = partner.marketplace.availableWorkPositions(bot).toHashSet()
                handler.interactions.interactionStands(partner.bot, InteractionPolicy.STANDARD_SIZE)
                    .filter { it in free }.minByOrNull { it.computeLongestDistance(bot.position) }
            } ?: return@withinVisitDeadline
            browseAttempts++
            bot.log("Approaching marketplace trader ${partner.bot.username} at ${partner.bot.position}.")
            if (!handler.webWalkTo(tile, fallback = false) || !availableAtMarket(partner) ||
                !bot.isViewableFrom(partner.bot) || !canTradeWith(partner.bot)) return@withinVisitDeadline
            if (!tryPlayerTrade()) attemptTrade(partner.bot)
        }
    }

    private fun approachTile(partner: TradeBotScript, distance: Int): Position? =
        partner.marketplace.availableWorkPositions(bot)
            .filter { it.isWithinDistance(partner.bot.position, distance) }
            .minByOrNull { it.computeLongestDistance(bot.position) }

    /**
     * Gives idle scammer merchants one rare opportunity per consideration interval, using carried stock only.
     */
    private fun considerPlayerScam(): Boolean {
        val now = System.currentTimeMillis()
        if (now < nextScamConsideration) return false
        nextScamConsideration = now + (30_000L..90_000L).random()
        if (!canAttemptPlayerScam() || PlayerTradeAdvertisementMarket.live.hasPriority(this)) return false
        val player = world.locator.findViewablePlayers(bot) {
            !it.isRealBot() && it.isWithinDistance(bot, 8)
        }.toList().randomOrNull() ?: return false
        consideringPlayerScam = true
        val started = try {
            PlayerTradeScams.approach(bot, player)
        } finally {
            consideringPlayerScam = false
        }
        if (!started) return false
        playerScamActive = true
        partnerSearch = null
        marketExperience.pause()
        return true
    }

    /**
     * Rebuilds ordinary trading quantities after a social exchange or a cancelled player-scam attempt.
     */
    private fun refreshSocialStock() {
        if (!playerScamActive) return
        playerScamActive = false
        partnerSearch = null
        marketExperience.clear()
        prepared = false
        prepared = reactivePlayer == null && computeOfferAndExpected() && refreshCarriedStock()
        if (!prepared || bot.inventory.computeRemainingSize() <= 1) {
            bankToPrepare("restocking what it trades")
        } else {
            cancelBankTrip()
        }
    }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean =
        withinVisitDeadline { super.travelToWorkZone(zone, bank) } ?: false

    /**
     * Bounds suspending work by the ordinary visit's absolute deadline or a targeted caller's deadline.
     * Idle expiry is checked between work cycles and by native acceptance, so a sale can renew it mid-action.
     * Cancellation unwinds native negotiations before a following activity can reuse their time or stock.
     */
    private suspend fun <T> withinVisitDeadline(action: suspend () -> T): T? {
        if (!ordinaryVisit && purchaseDeadline <= 0L) return action()
        val now = System.currentTimeMillis()
        val remaining = minOf(if (ordinaryVisit) visitBudget.maximumRemaining(now) else Long.MAX_VALUE,
            if (purchaseDeadline > 0L) purchaseDeadline - now else Long.MAX_VALUE)
        if (remaining <= 0L) {
            endSession("Marketplace visit deadline expired.")
            return null
        }
        return withTimeoutOrNull(remaining) { action() }.also {
            if (it == null) endSession("Marketplace visit deadline expired.")
        }
    }

    private fun purchaseExpired(): Boolean = tripPurchase?.invoke() == false ||
        purchaseDeadline > 0L && System.currentTimeMillis() >= purchaseDeadline

    /**
     * Gives direct human requests first choice, followed by the selected heard player advertisement.
     */
    private suspend fun tryPlayerTrade(): Boolean {
        val incoming = bot.tradeRequests.pollHumanRequests { canAcceptRequest(it) }
        if (incoming != null) {
            attemptTrade(incoming)
            return true
        }
        val advertised = PlayerTradeAdvertisementMarket.live.claim(this) ?: return false
        attemptTrade(advertised.entry.player, advertised)
        return true
    }

    override suspend fun prepareMarketplace(marketplace: BotMarketplace?): Boolean {
        if (browsing) return true
        if (marketplace == null) return true
        val tile = reserveTradingSpot()
        if (tile == null) {
            bot.log("Marketplace trading spots are full.")
            return false
        }
        return bot.position == tile || handler.webWalkTo(tile, fallback = false) && bot.position == tile
    }

    override fun snapshot(): BotScriptData? = null

    /**
     * Keeps every advertising session within its marketplace's exclusive trading slots.
     */
    private fun reserveTradingSpot(): Position? {
        val tile = marketplace.reserveTradingSpot(this)
        capacityBlocked = tile == null
        return tile
    }

    /**
     * Ends this visit without retaining another trading script in the work queue.
     */
    private fun deferTrading(reason: String, capacity: Boolean = false) {
        capacityBlocked = capacityBlocked || capacity
        endSession(reason)
    }

    /**
     * Inspects transferable ownership before banking, without reserving or moving any items.
     */
    private fun prospectiveStock(): Map<Int, Int> = offering.mapNotNull { quote ->
        val amount = minOf(quote.item.amount, BotTradeManager.transferableAmount(bot, quote.item.id))
        if (amount > 0) quote.item.id to amount else null
    }.toMap()

    /**
     * Matches a customer's stock against live, leased advertisers throughout all marketplaces.
     * A friend is chosen before others who are up to [FRIEND_DETOUR] tiles closer.
     */
    private suspend fun findBrowsePartner(stock: Map<Int, Int>, outsideView: Boolean = false): TradeBotScript? {
        val sessions = if (outsideView) marketplace.tradingSessions()
            else BotMarketplace.entries.flatMap { it.tradingSessions() }
        val candidates = sessions.filterIsInstance<TradeBotScript>()
            .filter { availableAtMarket(it) && canInitiateWith(it) && it.marketplace.tradingSpot(it) != null &&
                (!outsideView || !bot.isViewableFrom(it.bot)) }
            .sortedBy { it.bot.position.computeLongestDistance(bot.position) -
                if (BotFriendships.areFriends(bot, it.bot)) FRIEND_DETOUR else 0 }
        val ownIds = quantities(stock.toItems(), true).keys
        var checked = 0
        for (other in candidates) {
            if (!availableAtMarket(other) || other.marketplace.tradingSpot(other) == null) continue
            val buyer = if (buying) this else other
            val saleIds = if (buying) other.carriedOffer.keys.map(::unnotedId).toSet() else ownIds
            // Merchant stock and cosmetic browsing retain their existing secondary buying policies.
            if (buyer.purpose != BotTradePurpose.MERCHANT_BUY &&
                buyer.expected.none { unnotedId(it.item.id) in saleIds } &&
                saleIds.none(BotEquipmentPreferences::isCosmetic)) continue
            if (checked == MAX_ROUTING_CHECKS) break
            if (!allowRoutingCheck()) return null
            if (!availableAtMarket(other) || other.marketplace.tradingSpot(other) == null) continue
            checked++
            val actual = other.carriedOffer.mapValues { (id, amount) ->
                minOf(amount, other.bot.inventory.computeAmountForId(id))
            }.filterValues { it > 0 }
            val carried = if (prepared) stock.mapValues { (id, amount) ->
                minOf(amount, bot.inventory.computeAmountForId(id))
            }.filterValues { it > 0 } else stock
            if (planExchange(other, carried, actual) != null) return other
        }
        return null
    }

    /**
     * Shares a small exact-planning budget across stock selection and customer routing on each game tick.
     */
    private suspend fun allowRoutingCheck(): Boolean {
        if (routingTick == world.currentTick && routingChecks >= ROUTING_CHECKS_PER_TICK) {
            delay(600.milliseconds)
            if (!awaitActionSafety() || purchaseExpired() ||
                ordinaryVisit && visitBudget.expired(System.currentTimeMillis())) return false
        }
        if (routingTick != world.currentTick) {
            routingTick = world.currentTick
            routingChecks = 0
        }
        if (routingChecks >= ROUTING_CHECKS_PER_TICK) return false
        routingChecks++
        return true
    }

    /**
     * Counts both noted and unnoted purchases so a banked or carried delivery cannot be bought twice.
     */
    private fun specificDemand(): List<BotTradeItem> {
        if (purchaseExpired()) return emptyList()
        val target = purchaseTarget ?: return emptyList()
        val note = itemDef(target.id).notedId.orElse(-1)
        val owned = bot.itemTracker.count(target.id).toLong() +
            if (note >= 0) bot.itemTracker.count(note).toLong() else 0L
        val missing = (target.amount.toLong() - owned).coerceAtLeast(0).toInt()
        return if (missing == 0) emptyList() else
            productionPurchaseQuote(BotTradeItem(Item(target.id, missing), purchasePrice, BotTradePurpose.BUY, bot))
                ?.let(::listOf).orEmpty()
    }

    /** Refreshes intentions from current ownership and ends the session normally when nothing useful remains. */
    private fun computeOfferAndExpected(): Boolean {
        marketExperience.clear()
        val specificOwner = purchaseTarget?.id?.let { productionQuoteOwners[it] }
        val specificExpiry = purchaseTarget?.id?.let { productionQuoteExpiries[it] }
        productionQuotedIds.clear()
        expected.filter { BotFoodDemand.handles(bot, it.item.id) }.forEach {
            BotFoodDemand.identity(bot)?.let { identity -> foodQuoteIdentities.putIfAbsent(it.item.id, identity) }
        }
        productionQuoteExpiries.clear()
        productionQuoteOwners.clear()
        if (purchaseTarget != null && specificOwner != null && specificExpiry != null) {
            productionQuotedIds += purchaseTarget.id
            productionQuoteOwners[purchaseTarget.id] = specificOwner
            productionQuoteExpiries[purchaseTarget.id] = specificExpiry
        }
        bot.preferences.rebalanceWantedItems()
        actionableWants = BotTradeIntentions.purchases(bot).associateBy { it.id }
        val strategy = resolveTradePrice()
        tradePrice = strategy
        val offers = when {
            fundedSale != null -> {
                val id = fundedSale.guard.itemId
                val owned = BotTradeManager.transferableAmount(bot, id)
                val saleable = if (fundedSale.minedFireEssence)
                    BotTradeManager.saleableMinedFireEssence(bot, id, fundedSale.retained)
                else BotTradeManager.saleableAmount(bot, id)
                val amount = minOf(fundedSale.remaining, (owned - fundedSale.retained).coerceAtLeast(0),
                    saleable)
                val quoted = maxOf(fundedSale.guard.minimumPrice, fundedSale.quotedPrice)
                if (hasExchangeStock(id, amount))
                    listOf(BotTradeItem(Item(id, amount), quoted, purpose, bot))
                else emptyList()
            }
            saleTarget != null -> listOfNotNull(BotTradeManager.computeTargetedSaleItem(bot, strategy, saleTarget)
                ?.takeIf { BotTradeManager.hasNativeSaleStock(bot, saleTarget, it.item.amount) })
            !buying -> BotTradeManager.computeOfferItems(bot, strategy, purpose, nativeTrade = true,
                routineSale = ordinaryVisit, suppliesOnly = suppliesOnly)
            purchaseTarget != null -> listOfNotNull(BotTradeManager.computeBudgetedCoinOffer(bot, purpose,
                purchaseTarget.id, remainingPurchaseCoins ?: Int.MAX_VALUE))
            else -> BotTradeManager.computeBudgetedOfferItems(bot, strategy, purpose)
        }
        val wants = if (purchaseTarget == null) BotTradeManager.computeExpected(bot, strategy, purpose, offers)
        else BotTradeManager.affordablePurchases(specificDemand(), offers)
        val traders = (if (browsing) BotMarketplace.entries else listOf(marketplace))
            .flatMap { it.tradingSessions() }.filterIsInstance<TradeBotScript>().filter { availableAtMarket(it) }
        val candidates = if (buying) wants else offers
        val preferred = if (scanAdvertisedGoods)
            preferAdvertisedGoods(candidates, marketplace.tradingSessions().filterIsInstance<TradeBotScript>())
        else candidates
        // Preserve the buyer's budget allocation order; sellers favor stock with a current market match.
        val selected = if (purpose == BotTradePurpose.SELL && !merchantSelling || browsing && purpose == BotTradePurpose.BUY) {
            prioritizeMarketItems(preferred, offers, traders).take(1)
        } else preferred
        offering = if (buying) offers else selected
        expected = if (purpose == BotTradePurpose.BUY) selected.take(1) else if (buying) selected
        else BotTradeManager.computeExpected(bot, strategy, purpose, offering)
        if (buying) expected.forEach { quote ->
            BotTradeIntentions.productionLimit(bot, quote.item.id)?.let {
                productionQuotedIds += quote.item.id
                productionQuoteExpiries[quote.item.id] = it.expires
                productionQuoteOwners[quote.item.id] = it.identity
            }
        }
        cosmeticQuotes.clear()
        playerSurplusBids.clear()
        merchantQuotes.clear()
        barterPrices.clear()
        wantedBarterPrices.clear()
        merchantValuation = null
        messageTimer.reset()
        if (offering.isEmpty() || expected.isEmpty() ||
            TradeBasket.value(quantities(offering.map { it.item }, true), prices(offering)) <
            BotTradeManager.MINIMUM_OFFER_VALUE) {
            endSession("No useful trade intentions remain.")
            return false
        }
        return true
    }

    /**
     * Inspects prepared traders throughout this market, independently of the arriving bot's location.
     */
    private fun availableAtMarket(other: TradeBotScript): Boolean =
        other.bot !== bot && other.bot.state == EntityState.ACTIVE && other.prepared &&
            !other.browsing && !other.forceBanking && !other.negotiating &&
            !BotSocialInteractions.engaged(other.bot) && !BotConversations.engaged(other.bot) &&
            other.bot.scriptStack.current() === other && buying != other.buying &&
            (if (browsing) other.marketplace else marketplace).contains(other.bot.position) &&
            !checkBlacklisted(other.bot.username) && !other.checkBlacklisted(bot.username) &&
            other.bot.tradingWith == -1 && !other.bot.overlays.hasWindow()

    /** A targeted cash purchase needs one carried unit at a price both sides can accept. */
    private fun hasAffordableStock(id: Int, maximumAsk: Long): Boolean {
        // Match the unit price and note normalization used by ordinary basket planning.
        val ask = offering.lastOrNull { unnotedId(it.item.id) == id }?.price?.coerceAtLeast(1L) ?: return false
        return ask <= maximumAsk && carriedOffer.any { (stockId, amount) ->
            amount > 0 && unnotedId(stockId) == id && bot.inventory.computeAmountForId(stockId) > 0
        }
    }

    /**
     * Keeps every eligible intention, placing currently matchable stock first for capacity-limited withdrawal.
     * Later partners can match any retained item without waiting for a new banking trip.
     */
    private fun prioritizeMarketItems(candidates: List<BotTradeItem>, payment: List<BotTradeItem>,
                                      traders: List<TradeBotScript>): List<BotTradeItem> {
        val eligible = candidates.filter {
            buying || TradeBasket.value(quantities(listOf(it.item), true), prices(listOf(it))) >=
                BotTradeManager.MINIMUM_OFFER_VALUE
        }
        val matching = eligible.filter { candidate ->
            traders.any { other ->
                if (buying) {
                    TradeBasket.exchange(quantities(other.carriedOffer.toItems(), true),
                        quantities(listOf(candidate.item), true), prices(other.offering), prices(listOf(candidate)),
                        quantities(payment.map { it.item }, true), prices(payment)) != null
                } else {
                    TradeBasket.exchange(quantities(listOf(candidate.item), true),
                        quantities(other.expected.map { it.item }, true), prices(listOf(candidate)), prices(other.expected),
                        quantities(other.carriedOffer.toItems(), true), prices(other.offering)) != null
                }
            }
        }
        val remaining = eligible.filterNot { it in matching }
        return matching + if (buying) remaining else remaining.sortedByDescending {
            GatheringLiquidity.isEssence(it.item.id) && GatheringLiquidity.listingRoom(bot, it.item.id) > 0
        }
    }

    /**
     * Hears at most eight local advertisements without pricing offers, reading inventories or planning exchanges.
     * This only reorders an existing basket; urgent personal purchases keep their original priority.
     */
    private fun preferAdvertisedGoods(candidates: List<BotTradeItem>, traders: List<TradeBotScript>): List<BotTradeItem> {
        if (!scanAdvertisedGoods || candidates.isEmpty() || traders.isEmpty()) return candidates
        val hints = hashSetOf<Int>()
        val start = rand(traders.lastIndex)
        repeat(minOf(8, traders.size)) { offset ->
            val other = traders[(start + offset) % traders.size]
            if (other.marketplace != marketplace || !availableAtMarket(other) ||
                other.purpose == BotTradePurpose.MERCHANT_BUY) return@repeat
            val advertised = (if (buying) other.offering else other.expected).firstOrNull() ?: return@repeat
            if (advertised.item.id != COINS) hints += unnotedId(advertised.item.id)
        }
        if (hints.isEmpty()) return candidates
        val urgent = if (buying) candidates.filter {
            actionableWants[it.item.id]?.priority == WantedItemPriority.URGENT
        } else emptyList()
        val urgentIds = urgent.mapTo(hashSetOf()) { it.item.id }
        val ordinary = candidates.filterNot { it.item.id in urgentIds }
        return urgent + ordinary.filter { unnotedId(it.item.id) in hints } +
                ordinary.filterNot { unnotedId(it.item.id) in hints }
    }

    /**
     * Explains why a human request cannot enter a direct purchase before the native offer screen opens.
     */
    fun refuseHumanTradeRequest(other: Player): Boolean {
        if (other.isRealBot() || !buying || !prepared || forceBanking ||
            advertisementTrade?.entry?.player === other || canStartOrdinaryHumanTrade(other) ||
            PlayerTradeAdvertisementMarket.live.directPurchase(this, other) != null) return false
        val item = expected.singleOrNull()?.item
        val message = if (item == null) "I don't have enough coins for my current buys."
            else "I can't afford one ${tradeItemName(item.id)} right now."
        PlayerTradeAdvertisementMessages.notice(bot, other, "@blu@${bot.username}: $message@bla@")
        return true
    }

    /**
     * Repeats one configured advertisement, or a merchant buyer's preconfigured rotation.
     */
    private fun sendMessage() {
        if (browsing || reactivePlayer != null) return
        if (messageTimer.isRunning && messageTimer.elapsed().seconds < messageCooldown) return
        val directBuys = if (buying) {
            fundedDirectBuyQuotes(includeUrgent = purpose == BotTradePurpose.MERCHANT_BUY) ?: return
        } else null
        val advertised = directBuys?.let { listOf(it.primary) } ?: advertisedSaleStock()
        if (advertised.isEmpty()) return
        val variedSale = merchantSelling && advertised.size > 1
        val advertisedPurpose = when {
            buying -> purpose
            variedSale -> BotTradePurpose.MERCHANT_SELL
            else -> BotTradePurpose.SELL
        }
        val urgent = directBuys?.urgent.orEmpty()
        val namedQuotes = if (variedSale) emptyList() else advertised.take(1) + urgent
        val key = advertisedPurpose to namedQuotes.map { it.item.id to it.price }
        autotyper.configure(key) {
            messageCooldown = when {
                bot.preferences.lovesActivity(BotActivity.MERCHANTING) -> BotTradeManager.STRONG_MERCHANT_COOLDOWN
                bot.preferences.likesActivity(BotActivity.MERCHANTING) -> BotTradeManager.MERCHANT_COOLDOWN
                bot.preferences.hatesActivity(BotActivity.MERCHANTING) -> BotTradeManager.HATE_COOLDOWN
                else -> BotTradeManager.REGULAR_COOLDOWN
            }.random()
            if (purpose == BotTradePurpose.MERCHANT_BUY) {
                val format = BotTradeManager.advertiseTrade(bot, null, purpose)
                val messages = mutableListOf(BotTradeMessage(BotMerchantSpecialty.forBot(bot).advertisement,
                    format.color, format.effect))
                if (urgent.isNotEmpty()) {
                    val entries = urgent.map { "${itemName(it.item.id)} ${NumberUtils.formatPrice(it.price)} ea" }
                    val both = "Buying: ${entries.joinToString(" / ")}"
                    val text = if (both.length <= 80) both else "Buying: ${entries.first()}"
                    messages += BotTradeMessage(text, format.color, format.effect)
                }
                messages
            } else if (variedSale) {
                listOf(BotTradeManager.advertiseTrade(bot, null, advertisedPurpose))
            } else {
                val item = advertised.first()
                val generated = BotTradeManager.advertiseTrade(bot, item, advertisedPurpose)
                val priority = actionableWants[item.item.id]?.priority
                val category = if (buying) BotTradeBuyingPolicy.buyingAdvertisement(bot, item.item.id) else null
                if (category != null) {
                    listOf(BotTradeMessage(category, generated.color, generated.effect))
                } else if (buying && priority == WantedItemPriority.LOW && BotEquipmentPreferences.isCosmetic(item.item.id)) {
                    listOf(BotTradeMessage("Collecting: ${itemName(item.item.id)} ${NumberUtils.formatPrice(item.price)} ea",
                        generated.color, generated.effect))
                } else if (buying && priority != WantedItemPriority.URGENT && purchaseTarget == null) {
                    val header = listOf("Buying", "WTB:", "B:").random()
                    listOf(BotTradeMessage("$header ${itemName(item.item.id)} ${NumberUtils.formatPrice(item.price)} ea",
                        generated.color, generated.effect))
                } else listOf(generated)
            }
        }
        if (!messageTimer.isRunning || messageTimer.elapsed().seconds >= messageCooldown) {
            autotyper.next()?.let {
                val sent = bot.output.chat(it.text, it.color, it.effect)
                if (sent) {
                    if (variedSale) marketExperience.clear()
                    else if (marketExperienceReady()) {
                        val item = advertised.first()
                        marketExperience.advertise(item.item.id, buying, item.price, System.currentTimeMillis())
                    }
                }
            }
            messageTimer.reset().start()
        }
    }

    /**
     * Samples one advertised basket at most once per second without searching players or item definitions.
     */
    private fun sampleMarketExperience() {
        val now = System.currentTimeMillis()
        if (now < nextExperienceSample) return
        nextExperienceSample = now + 1_000L
        if (marketExperienceReady()) marketExperience.sample(now) else marketExperience.pause()
    }

    /**
     * Only an idle, prepared advertiser at its leased tile can accumulate unsuccessful market exposure.
     */
    private fun marketExperienceReady(): Boolean =
        reactivePlayer == null && purpose != BotTradePurpose.MERCHANT_BUY && !browsing && prepared &&
            !forceBanking && !negotiating && marketplace.tradingSpot(this) == bot.position &&
            bot.scriptStack.current() === this && ActionSafety.NON_COMBAT.allows(bot) &&
            !bot.overlays.hasWindow() && bot.walking.isEmpty && !bot.navigator.isActive

    /**
     * Captures qualified unsuccessful exposure before normal expiry releases its trading position or stock.
     */
    private fun completedMarketExposure(): BotMarketExperience.Failure? {
        val quote = marketExperienceQuote() ?: return null
        return if (marketExperienceReady() && marketExperienceStillUseful(quote))
            marketExperience.unsuccessful(quote.item.id, buying, quote.price) else null
    }

    /**
     * Uses the first actually carried sale stack or the ordinary buyer's one advertised commodity.
     */
    private fun marketExperienceQuote(): BotTradeItem? =
        if (buying) expected.firstOrNull() else offering.firstOrNull { quote ->
            carriedOffer.any { (id, amount) -> amount > 0 && unnotedId(id) == quote.item.id &&
                bot.inventory.computeAmountForId(id) > 0 }
        }

    /**
     * An unaffordable or already fulfilled purchase is not evidence that its bid was too low.
     */
    private fun marketExperienceStillUseful(quote: BotTradeItem): Boolean {
        if (!buying) return true
        val target = purchaseTarget?.takeIf { it.id == quote.item.id }?.amount
            ?: actionableWants[quote.item.id]?.target ?: return false
        if (bot.totalItemAmount(quote.item.id) >= target) return false
        val payment = offering.mapNotNull {
            val count = minOf(it.item.amount, bot.inventory.computeAmountForId(it.item.id))
            if (count > 0) BotTradeItem(Item(it.item.id, count), it.price, it.purpose, bot) else null
        }
        val affordable = BotTradeManager.affordablePurchases(listOf(quote), payment).isNotEmpty()
        val definition = itemDef(quote.item.id)
        val physical = definition.notedId.orElse(quote.item.id)
        return affordable && bot.inventory.hasSpaceFor(Item(physical))
    }

    /**
     * Describes the carried sale stock by commodity, combining ordinary items and bank notes.
     */
    private fun advertisedSaleStock(): List<BotTradeItem> {
        val carried = quantities(humanSaleStock().toItems(), true)
        return offering.distinctBy { it.item.id }.mapNotNull { quote ->
            val amount = carried[quote.item.id] ?: 0
            if (amount > 0) BotTradeItem(Item(quote.item.id, amount), quote.price, quote.purpose, bot) else null
        }
    }

    /**
     * Prepares a current advertised purchase without claiming the player or sending a message.
     * Pending bot approaches may inspect their own higher-priority opportunity before yielding.
     */
    internal fun advertisementCandidate(market: PlayerTradeAdvertisementMarket,
                                        entry: PlayerTradeAdvertisementRegistry.Entry,
                                        advertised: PlayerTradeAdvertisement,
                                        allowPendingBotApproach: Boolean = false,
                                        remembered: PlayerTradeAdvertisementMarket.Remembered? = null,
                                        offered: Collection<Item> = emptyList(),
                                        receiving: Map<Int, Int> = emptyMap()): Opportunity? {
        if (!market.allowsTradeAt(entry.player) || !market.allowsTradeAt(bot) ||
            !advertisementReady(entry.player, allowPendingBotApproach, continuing = remembered != null)) return null
        val remaining = entry.remainingQuantity(advertised)
        if (remaining == 0) return null
        if (advertised.direction == PlayerTradeAdvertisement.Direction.BUY) {
            return advertisedSaleCandidate(market, entry, advertised, remembered, offered, receiving)
        }
        if (fundedSale != null) return null
        val coins = playerCoins(offered)
        if (coins <= 0) return null
        val funding = mapOf(COINS to coins)
        val inspection = advertised.requiresInspection
        val id = remembered?.pricing?.itemId ?: advertised.itemIds.singleOrNull()
        if (inspection && !advertisementProfile.merchant && !curiousVisit) return null
        if (id == null) {
            return Opportunity(market, this, entry, advertised, null, null, funding, true,
                remembered?.counterSent == true, remembered != null)
        }
        if (!playerMaySell(id)) return null
        val pricing = remembered?.pricing ?: advertisementPricing(market, entry, advertised, id)
            ?: return null
        val context = Opportunity(market, this, entry, advertised, pricing, null, funding, inspection,
            remembered?.counterSent == true, remembered != null)
        context.communicated = remembered != null
        context.plan = advertisementPaymentPlan(context, remaining ?: Int.MAX_VALUE,
            funding, receiving, offered) ?: return null
        return context
    }

    /**
     * Offers only the exact requested commodity from transferable surplus. A selected nearby seller may preview
     * banked goods; its one-shot visit replaces that preview with physically carried stock before requesting trade.
     */
    private fun advertisedSaleCandidate(market: PlayerTradeAdvertisementMarket,
                                        entry: PlayerTradeAdvertisementRegistry.Entry,
                                        advertised: PlayerTradeAdvertisement,
                                        remembered: PlayerTradeAdvertisementMarket.Remembered?,
                                        offered: Collection<Item>, receiving: Map<Int, Int>): Opportunity? {
        val id = advertised.itemIds.singleOrNull() ?: return null
        if (id == COINS || !itemDef(id).isTradeable) return null
        val allowance = carriedOffer.filterKeys { unnotedId(it) == id }
        if (!(reactiveBuyer != null && reactiveSalePreparing) && humanSaleStock(offered).keys.none {
                unnotedId(it) == id
            }) return null
        val ask = offering.firstOrNull { unnotedId(it.item.id) == id }?.price ?: return null
        val pricing = remembered?.pricing ?: market.pricing(entry, bot, advertised, id) {
            PlayerTradeAdvertisementPolicy.saleQuote(advertised, ask)?.let {
                Pricing(id, ask, it)
            }
        } ?: return null
        val context = Opportunity(market, this, entry, advertised, pricing, null, allowance,
            false, remembered?.counterSent == true, remembered != null)
        context.communicated = remembered?.pricing != null
        context.plan = advertisedSalePlan(context, receiving, offered) ?: return null
        return context
    }

    /**
     * Bounds an explicit sale by remaining requested quantity, current carried goods, and the human's payment
     * value. Before payment appears the bot displays its available quantity at the captured asking terms.
     */
    private fun advertisedSalePlan(context: Opportunity, receiving: Map<Int, Int>,
                                   offered: Collection<Item>): PlayerTradeAdvertisementPayment.Plan? {
        val pricing = context.pricing ?: return null
        val physical = if (reactiveBuyer != null && reactiveSalePreparing) context.allowance
            else currentAdvertisementFunding(context.allowance, offered)
        val stock = quantities(physical.toItems(), true)
        val available = minOf(stock[pricing.itemId] ?: 0,
            context.entry.remainingQuantity(context.offer) ?: Int.MAX_VALUE,
            if (reactiveBuyer != null) PlayerTradeSaleStock.available(bot, pricing.itemId, offered) else Int.MAX_VALUE)
        if (available <= 0) return null
        val budget = if (receiving.isEmpty()) Long.MAX_VALUE else playerPaymentValue(receiving)
        val quantity = PlayerTradeAdvertisementPayment.affordableQuantity(context.offer, pricing.quote, available, budget)
        if (quantity <= 0) return null
        val cost = PlayerTradeAdvertisementPayment.cost(context.offer, pricing.quote, quantity) ?: return null
        val payment = carriedQuantities(mapOf(pricing.itemId to quantity), physical)
        if (payment.isEmpty()) return null
        return PlayerTradeAdvertisementPayment.Plan(quantity, payment, cost, cost)
    }

    /**
     * Checks live permissions without excluding the particular unanswered bot approach being interrupted.
     */
    private fun advertisementReady(other: Player, allowPendingBotApproach: Boolean = false,
                                   continuing: Boolean = false, inAttempt: Boolean = false): Boolean {
        val detachedReactive = reactivePlayer === other && reactiveOpportunity == null && isIdle() &&
                bot.scriptStack.current() === reactivePrevious && reactiveReady(bot, other)
        if (!bot.isRealBot() || other.isRealBot() || bot.state != EntityState.ACTIVE ||
            other.state != EntityState.ACTIVE || !prepared || forceBanking ||
            BotSocialInteractions.engaged(bot) || BotConversations.engaged(bot) ||
            bot.scriptStack.current() !== this && !detachedReactive || !bot.isAlive || bot.isLocked ||
            !isActionSafe() ||
            bot.combat.target != null || bot.reflex.activeReflex != null ||
            world.getPlayer(bot.usernameHash).orElse(null) !== bot ||
            world.getPlayer(other.usernameHash).orElse(null) !== other ||
            checkBlacklisted(other.username) || TRADE !in bot.contextMenu ||
            other.usernameHash in bot.ignores || bot.usernameHash in other.ignores ||
            !other.isViewableFrom(bot) || !bot.isViewableFrom(other)) return false
        val mine = bot.overlays[OfferTradeInterface::class]
        val theirs = other.overlays[OfferTradeInterface::class]
        val matching = mine?.other === other && theirs?.other === bot
        if (!matching && !PlayerTradeAdvertisementMessages.allowsTrade(bot, other)) return false
        if (bot.overlays.hasWindow() && !((continuing || inAttempt) && matching)) return false
        if (other.overlays.hasWindow() && !matching) return false
        if (reactiveBuyer !== other && other.tradingWith != -1 && other.tradingWith != bot.index && !matching) return false
        if (inAttempt) return pendingPartner === other
        if (reactivePlayer != null) {
            if (reactivePlayer !== other || !bot.position.isWithinDistance(other.position, Position.VIEWING_DISTANCE)) return false
        } else if (!(browsingMarket ?: marketplace).contains(bot.position)) return false
        return !negotiating || continuing && pendingPartner === other ||
                allowPendingBotApproach && pendingPartner.isRealBot() && !bot.overlays.hasWindow()
    }

    /**
     * Includes payment already on this bot's offer screen so replanning cannot repeatedly withdraw and re-add it.
     */
    private fun currentAdvertisementFunding(allowance: Map<Int, Int>, offered: Collection<Item> = emptyList()): Map<Int, Int> {
        val held = bot.inventory.filterNotNull() + offered
        val dynamic = held.filter { it.isDynamic }.map { it.id }.toSet()
        val amounts = quantities(held.filter { !it.isDynamic && it.itemDef.isTradeable })
        return allowance.mapNotNull { (id, limit) ->
            val amount = minOf(limit, amounts[id] ?: 0)
            if (amount > 0 && id !in dynamic) id to amount else null
        }.toMap()
    }

    /**
     * Counts copies the bot still needs for its own equipment or activities, including ownership of bank notes.
     */
    private fun playerWantedQuantity(id: Int): Int {
        val target = purchaseTarget?.takeIf { it.id == id }?.amount
            ?: BotTradeIntentions.productionLimit(bot, id)?.target
            ?: BotTradeBuyingPolicy.demand(bot, id)?.target
            ?: return 0
        return (target.toLong() - bot.totalItemAmount(id)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Identifies the gear facts that may change a quote before it is communicated.
     *
     * @author lare96
     */
    private data class GearQuoteInputs(val key: String?, val wanted: Int, val maximum: Long, val coins: Int)

    /**
     * Captures one maximum valuation and haggle decision for the current terms and equipment assessment.
     */
    private fun advertisementPricing(market: PlayerTradeAdvertisementMarket,
                                     entry: PlayerTradeAdvertisementRegistry.Entry,
                                     advertised: PlayerTradeAdvertisement, id: Int): Pricing? {
        val concrete = concreteAdvertisement(advertised, id)
        val needed = playerWantedQuantity(id)
        val gear = BotGearDemand.equipmentNeed(bot, id)
        val wanted = needed > 0
        val maximum = if (gear == null) playerUnitBid(id, wanted) else equipmentBid(id, advertisedUnitPrice(concrete))
        val inputs = if (BotEquipmentPreferences.reviews(bot, id))
            GearQuoteInputs(gear?.key, needed, maximum, playerCoins()) else null
        return market.pricing(entry, bot, advertised, id, inputs) {
            PlayerTradeAdvertisementPolicy.quote(concrete, maximum, advertisementProfile,
                if (wanted) rand().nextDouble() else 1.0, rand().nextDouble())
                ?.let { Pricing(id, maximum, it, unexpected = !wanted, gearKey = gear?.key) }
        }
    }

    private fun advertisedUnitPrice(offer: PlayerTradeAdvertisement): Long? = offer.price?.let { price ->
        when (price.basis) {
            PlayerTradeAdvertisement.PriceBasis.EACH -> price.coins
            PlayerTradeAdvertisement.PriceBasis.TOTAL -> offer.quantity?.let { (price.coins - 1) / it + 1 }
            PlayerTradeAdvertisement.PriceBasis.UNCLEAR -> null
        }
    }

    /**
     * Unclear wording is inspected as an unpriced offer instead of becoming a guessed asking price.
     */
    private fun concreteAdvertisement(advertised: PlayerTradeAdvertisement, id: Int): PlayerTradeAdvertisement =
        advertised.copy(itemIds = setOf(id), price = advertised.price?.takeUnless {
            it.basis == PlayerTradeAdvertisement.PriceBasis.UNCLEAR ||
                    it.basis == PlayerTradeAdvertisement.PriceBasis.TOTAL && advertised.quantity == null
        })

    /** Owns request, negotiation, and cleanup for one participant, including every unsuccessful return path. */
    private suspend fun attemptTrade(other: Player) = attemptTrade(other, null)

    /**
     * Runs an advertised or ordinary trade through the same request, offer and confirmation lifecycle.
     */
    private suspend fun attemptTrade(other: Player, advertised: Opportunity?) {
        if (other.isRealBot()) withinVisitDeadline { negotiateTrade(other, advertised) }
        else negotiateTrade(other, advertised)
    }

    private suspend fun negotiateTrade(other: Player, advertised: Opportunity?) {
        val feedback = if (other.isRealBot()) null else BotTradeFeedback(bot, other)
        val partner = (other as? Bot)?.scriptStack?.current() as? TradeBotScript
        val guardedPair = partner?.let(::isGuardedMarketPair) == true
        val existing = bot.overlays[OfferTradeInterface::class]?.takeIf { it.other === other }
        val direct = if (advertised == null && !other.isRealBot())
            PlayerTradeAdvertisementMarket.live.directPurchase(this, other)?.takeIf { it.market.claimDirectPurchase(it) }
        else null
        if (existing == null && feedback != null && advertised == null && direct == null &&
            !canStartOrdinaryHumanTrade(other)) return
        negotiating = true
        marketExperience.pause()
        pendingPartner = other
        var success = false
        var yieldedToPlayer = false
        var advertisement = advertised ?: direct
        try {
            advertisementTrade = advertisement
            val offer = if (existing != null) {
                BotTradeOfferStage(bot, other, BotTradeRequestStage(bot, other))
            } else {
                val request = BotTradeRequestStage(bot, other)
                val context = advertisement
                if (context != null) {
                    request.sendAndAwait(beforeRequest = {
                        if (!advertisementApproachAlive(context)) false else {
                            context.plan = advertisementPlan(context, emptyMap(), emptyList())
                            !purchaseExpired() && (context.pricing == null || context.plan != null) &&
                                announceAdvertisement(context)
                        }
                    }, canContinue = { advertisementApproachAlive(context) })
                } else request.sendAndAwait {
                    val proceed = if (!other.isRealBot()) !purchaseExpired() && canStartOrdinaryHumanTrade(other)
                        else !hasHumanRequest() && !PlayerTradeAdvertisementMarket.live.hasPriority(this)
                    if (!proceed) yieldedToPlayer = true
                    proceed
                }
            } ?: return
            activeTrade = offer
            val context = advertisement
            if (context != null) {
                if (context.response == null && context.market.registry.find(other) === context.entry) {
                    waitFor(2.seconds) {
                        context.response = context.market.registry.resume(context.entry, bot)
                        context.response != null || context.market.registry.find(other) !== context.entry
                    }
                    if (context.response == null && context.market.registry.find(other) === context.entry) {
                        bot.overlays[OfferTradeInterface::class]?.takeIf { it.other === other }?.let {
                            feedback?.awaitResponse(it, "That advertised deal is already in use. Please trade me again later.") { false }
                        }
                        return
                    }
                }
                // An incoming reciprocal request may open the screen before the submission prerequisite runs.
                success = negotiateAdvertisement(offer, context, checkNotNull(feedback))
            } else {
                // The quote must still be live when the native screen opens; this snapshot then stays fixed.
                val remembered = if (other.isRealBot()) emptyList() else
                    PlayerTradeAdvertisementMarket.live.rememberedOffers(this, other)
                success = negotiate(offer, other, remembered, feedback) {
                    advertisement = it
                    advertisementTrade = it
                }
            }
            if (success) {
                prepared = false
                partnerSearch = null
                if (reactivePlayer == null && computeOfferAndExpected()) {
                    // Keep the market position while carried supplies can fund another exchange.
                    prepared = refreshCarriedStock()
                    if (!prepared || bot.inventory.computeRemainingSize() <= 1) {
                        bankToPrepare("restocking what it trades")
                    } else {
                        cancelBankTrip()
                    }
                }
            }
        } finally {
            if (!success) {
                // Requests can open a screen just before cancellation resumes the coroutine.
                BotTradeStage(bot, other).decline()
                if (!yieldedToPlayer && advertisement?.communicated != true) {
                    addBlacklisted(other.username, if (other.isRealBot() && !guardedPair) 5.minutes else 5.seconds)
                }
            }
            activeTrade = null
            if (bot.tradingWith == other.index) bot.tradingWith = -1
            // A recruited seller owns its response until finish has restored the paused activity's state.
            if (reactiveBuyer == null) advertisement?.let { it.market.release(it) }
            advertisementTrade = null
            pendingPartner = null
            negotiating = false
        }
    }

    /**
     * Keeps an unanswered advertised approach live without claiming another offer or rerolling its quote.
     */
    private fun advertisementApproachAlive(context: Opportunity): Boolean {
        val registry = context.market.registry
        val current = if (reactiveBuyer != null) playerPurchaseCurrent(context) else {
            context.response?.let(registry::isCurrent)
                ?: (context.continuation && registry.find(context.entry.player) === context.entry)
        }
        if (!context.market.allowsTradeAt(context.entry.player) || !context.market.allowsTradeAt(bot)) return false
        if (!current || !advertisementReady(context.entry.player, continuing = true, inAttempt = true)) return false
        if (context.offer.direction == PlayerTradeAdvertisement.Direction.BUY) {
            return advertisedSalePlan(context, emptyMap(), emptyList()) != null
        }
        val coins = playerCoins(emptyList())
        val pricing = context.pricing ?: return coins > 0
        val minimum = PlayerTradeAdvertisementPayment.cost(concreteAdvertisement(context.offer, pricing.itemId),
            pricing.quote, 1) ?: return false
        return coins >= minimum
    }

    /**
     * Sends a price counteroffer at most once and records the communicated deal for player-initiated acceptance.
     */
    private fun announceAdvertisement(context: Opportunity): Boolean {
        val pricing = context.pricing
        if (pricing != null && !context.counterSent && (pricing.quote.counteroffer ||
            context.offer.direction == PlayerTradeAdvertisement.Direction.BUY && !context.communicated)) {
            val plan = context.plan ?: return false
            val units = if (pricing.quote.price.basis == PlayerTradeAdvertisement.PriceBasis.EACH) "ea"
                else context.offer.quantity?.let { "for ${numF(it)}" } ?: return false
            val prefix = "${numF(pricing.quote.price.coins)}gp $units "
            val suffix = "; up to ${numF(plan.quantity)}. Trade me."
            val room = 80 - prefix.length - suffix.length
            if (room <= 0) return false
            val name = itemDef(pricing.itemId).name.take(room)
            if (!PlayerTradeAdvertisementMessages.counteroffer(bot, context.entry.player, prefix + name + suffix)) return false
            context.counterSent = true
        }
        context.market.remember(context)
        return true
    }

    /**
     * Explains a partial quantity only to the participant, respecting their current Trade/compete setting.
     */
    private fun notifyAdvertisementQuantity(context: Opportunity, plan: PlayerTradeAdvertisementPayment.Plan) {
        val previous = context.lastNotifiedQuantity
        if (previous == null && context.offer.quantity?.let { plan.quantity >= it } == true) return
        if (previous != null && (plan.quantity >= previous || context.quantityShrinkNotified)) return
        val id = context.pricing?.itemId ?: return
        if (!PlayerTradeAdvertisementMessages.notice(bot, context.entry.player,
                "$ADVERTISEMENT_NOTICE_COLOR${bot.username} wants up to ${numF(plan.quantity)} " +
                        "${itemDef(id).name}.@bla@")) return
        context.quantityNotified = true
        context.lastNotifiedQuantity = plan.quantity
        if (previous != null) context.quantityShrinkNotified = true
    }

    /**
     * Replans from carried cash and the original lot ratio after each offer change.
     */
    private fun advertisementPlan(context: Opportunity, receiving: Map<Int, Int>,
                                  offered: Collection<Item>): PlayerTradeAdvertisementPayment.Plan? =
        advertisementPlan(context, receiving, offered, false)

    /**
     * Calculates the useful maximum for the observed physical form, independent of how many units the player has
     * added so far. Quantity notices therefore remain truthful while the player builds a stack one item at a time.
     */
    private fun advertisementMaximumPlan(context: Opportunity, receiving: Map<Int, Int>,
                                         offered: Collection<Item>): PlayerTradeAdvertisementPayment.Plan? =
        advertisementPlan(context, receiving, offered, true)

    private fun advertisementPlan(context: Opportunity, receiving: Map<Int, Int>, offered: Collection<Item>,
                                  maximum: Boolean): PlayerTradeAdvertisementPayment.Plan? {
        if (context.offer.direction == PlayerTradeAdvertisement.Direction.BUY) {
            return advertisedSalePlan(context, if (maximum) emptyMap() else receiving, offered)
        }
        val received = quantities(receiving.toItems(), true)
        val id = if (received.isEmpty()) context.pricing?.itemId else received.keys.singleOrNull()
        if (id == null || !playerMaySell(id) || context.pricing?.let { it.itemId != id } == true ||
            context.offer.itemIds.isNotEmpty() && id !in context.offer.itemIds) return null
        val pricing = context.pricing ?: advertisementPricing(context.market, context.entry, context.offer, id)
            ?: return null
        context.pricing = pricing
        val stockLimit = context.entry.remainingQuantity(context.offer) ?: Int.MAX_VALUE
        val wanted = minOf(stockLimit, if (maximum) Int.MAX_VALUE else received[id] ?: Int.MAX_VALUE)
        val funding = currentAdvertisementFunding(context.allowance, offered)
        val physical = if (maximum) receiving.mapValues { Int.MAX_VALUE } else receiving
        return advertisementPaymentPlan(context, wanted, funding, physical, offered)
    }

    /**
     * Bounds a payment by the physical goods that fit after that payment leaves the inventory. Before inspection,
     * noteable goods may arrive as notes; once goods are offered their actual physical ids determine capacity.
     * Only the at-most-inventory-sized non-stackable tail needs a descending search.
     */
    private fun advertisementPaymentPlan(context: Opportunity, wanted: Int, funding: Map<Int, Int>,
                                         receiving: Map<Int, Int>, offered: Collection<Item>): PlayerTradeAdvertisementPayment.Plan? {
        val pricing = context.pricing ?: return null
        val gear = pricing.gearKey?.let { key ->
            BotGearDemand.equipmentNeed(bot, pricing.itemId)?.takeIf { it.key == key } ?: return null
        }
        val requested = if (gear == null) wanted else minOf(wanted, 1)
        val held = quantities((bot.inventory.filterNotNull() + offered).filter { !it.isDynamic })
        val incoming = if (receiving.isEmpty()) {
            val definition = itemDef(pricing.itemId)
            mapOf(definition.notedId.orElse(pricing.itemId) to requested)
        } else receiving
        val available = incoming.toSortedMap().mapNotNull { (id, amount) ->
            val limit = if (itemDef(id).isStackable) Int.MAX_VALUE - (held[id] ?: 0) else bot.inventory.capacity()
            minOf(amount, limit).takeIf { it > 0 }?.let { id to it }
        }.sortedByDescending { itemDef(it.first).isStackable }
        val stackable = available.filter { itemDef(it.first).isStackable }.sumOf { it.second.toLong() }
        var limit = minOf(requested.toLong(), available.sumOf { it.second.toLong() }).toInt()
        val stagedCoins = quantities(offered)[COINS]?.toLong() ?: 0L
        val carriedCoins = minOf(funding[COINS] ?: 0, remainingPurchaseCoins ?: Int.MAX_VALUE)
        val optionalCoins = minOf(carriedCoins.toLong(), BotCashBudget.optionalCoins(bot, stagedCoins)).toInt()
        val essential = BotCashBudget.essentialQuantity(bot, pricing.itemId)
        val advertised = concreteAdvertisement(context.offer, pricing.itemId)
        repeat(bot.inventory.capacity() + 1) {
            val regular = PlayerTradeAdvertisementPayment.cashPlan(advertised,
                pricing.quote, pricing.maximumUnitPrice, limit, optionalCoins)
            val urgent = if (essential > (regular?.quantity ?: 0) && carriedCoins > optionalCoins)
                PlayerTradeAdvertisementPayment.cashPlan(advertised, pricing.quote, pricing.maximumUnitPrice,
                    minOf(limit, essential), carriedCoins) else null
            val plan = if (urgent != null && urgent.quantity > (regular?.quantity ?: 0)) urgent
                else regular ?: return null
            if (gear != null && plan.cost > BotGearDemand.priceCeiling(bot, pricing.itemId)) return null
            val projected = projectedAdvertisementInventory(context, plan.payment, offered) ?: return null
            var remaining = plan.quantity
            val delivery = available.mapNotNull { (id, amount) ->
                val take = minOf(amount, remaining)
                remaining -= take
                if (take > 0) Item(id, take) else null
            }
            if (remaining == 0 && projected.hasSpaceForAll(delivery)) return plan
            if (plan.quantity.toLong() <= stackable) return null
            limit = plan.quantity - 1
        }
        return null
    }

    /**
     * Projects the native standard inventory after the chosen physical payment without changing real containers.
     * Already-offered payment is included, so spending the rest of a stack correctly frees its occupied slot.
     */
    private fun projectedAdvertisementInventory(context: Opportunity, payment: Map<Int, Int>,
                                                offered: Collection<Item>): ItemContainer? {
        val selected = advertisementPhysicalPayment(context, payment, offered)
        if (selected.isEmpty()) return null
        val remaining = selected.toMutableMap()
        val projected = ItemContainer(bot.inventory.capacity(), StackPolicy.STANDARD, -1)
        for (item in bot.inventory.filterNotNull() + offered) {
            val consumed = if (item.isDynamic) 0 else minOf(item.amount, remaining[item.id] ?: 0)
            if (consumed > 0) remaining[item.id] = remaining.getValue(item.id) - consumed
            val amount = item.amount - consumed
            if (amount > 0) {
                val kept = if (amount == item.amount) item else item.withAmount(amount)
                if (!projected.hasSpaceFor(kept)) return null
                projected.add(kept)
            }
        }
        return projected.takeIf { remaining.values.none { it > 0 } }
    }

    /**
     * Maps a normalized advertised payment to currently held physical ids, including already-offered notes.
     */
    private fun advertisementPhysicalPayment(context: Opportunity, selected: Map<Int, Int>,
                                             offered: Collection<Item>): Map<Int, Int> {
        val remaining = selected.toMutableMap()
        val physical = currentAdvertisementFunding(context.allowance, offered)
        val result = linkedMapOf<Int, Int>()
        for ((id, available) in physical.toSortedMap()) {
            val base = unnotedId(id)
            val amount = minOf(available, remaining[base] ?: 0)
            if (amount > 0) {
                result[id] = amount
                remaining[base] = remaining.getValue(base) - amount
            }
        }
        return if (remaining.values.any { it > 0 }) emptyMap() else result
    }

    /**
     * Cancels only the script-owned advertised attempt when its marketplace visit is stopped or paused.
     */
    private fun cancelAdvertisementTrade() {
        advertisementTrade?.let {
            BotTradeStage(bot, it.entry.player).decline()
            it.market.release(it)
        }
        advertisementTrade = null
    }

    /**
     * Records a completed delivery once, including a trade whose original advertisement expired while open.
     */
    private fun completeAdvertisement(context: Opportunity, plan: PlayerTradeAdvertisementPayment.Plan) {
        if (context.completed) return
        context.completed = true
        context.market.completed(context, plan.quantity)
    }

    /**
     * Negotiates one advertised commodity at its captured terms, requiring the entire received quantity to be paid.
     * The normal stage finisher still validates both participants and baskets on both acceptance screens.
     */
    private suspend fun negotiateAdvertisement(offer: BotTradeOfferStage, context: Opportunity,
                                               feedback: BotTradeFeedback): Boolean {
        if (context.offer.direction == PlayerTradeAdvertisement.Direction.BUY) {
            return negotiateAdvertisedSale(offer, context, feedback)
        }
        val timer = Stopwatch.createStarted()
        val timing = BotTradeOfferTiming()
        while (true) {
            val screen = bot.overlays[OfferTradeInterface::class] ?: return false
            if (screen.other !== context.entry.player) return false
            if (warnExpiredTrade(screen, feedback)) return false
            if (!awaitPlayerOffer(screen, timer, timing)) continue
            val revision = screen.otherOffer.revision
            val mine = offer.getTradeItems()
            val theirs = offer.getOtherTradeItems()
            val untradeable = theirs.firstOrNull { it.isDynamic || !it.itemDef.isTradeable }
            if (untradeable != null) {
                feedback.awaitOfferEdit(screen, revision, "Please remove ${tradeItemName(untradeable.id)}. It can't be traded.")
                continue
            }
            val own = quantities(mine)
            val receiving = quantities(theirs)
            val plan = advertisementPlan(context, receiving, mine)
            if (plan == null && (context.pricing != null || receiving.isNotEmpty())) {
                val id = context.pricing?.itemId
                val received = quantities(theirs, true)
                val message = if (id != null && received.isNotEmpty() && (received.size != 1 || id !in received))
                    buyingCommodityAdjustment(id, received)
                else if (id == null) "Please add the item you're selling so I can make an offer."
                else "I can't pay for that many ${tradeItemName(id)}. Please offer fewer, or use bank notes for a large stack."
                feedback.awaitOfferEdit(screen, revision, message)
                continue
            }
            context.plan = plan
            if (!announceAdvertisement(context)) {
                feedback.awaitOfferEdit(screen, revision, "I can't use that advertised price for this offer. Please trade me again for a new quote.")
                continue
            }
            if (plan != null) {
                val maximum = if (receiving.isEmpty()) plan else advertisementMaximumPlan(context, receiving, mine)
                if (maximum != null) notifyAdvertisementQuantity(context, maximum)
            }
            val target = if (plan == null) emptyMap() else advertisementPhysicalPayment(context, plan.payment, mine)
            if (plan != null && target.isEmpty()) {
                feedback.awaitOfferEdit(screen, revision, "I no longer have the payment I quoted. Please offer a smaller quantity.")
                continue
            }
            if (own != target) {
                if (!applyTarget(offer, target) { screen.otherOffer.revision == revision }) {
                    feedback.awaitOfferEdit(screen, revision, "I couldn't put my quoted payment on the trade screen. Please offer a smaller quantity.")
                }
                continue
            }
            val normalized = quantities(theirs, true)
            val id = context.pricing?.itemId
            val valid = plan != null && id != null && own.isNotEmpty() && normalized.size == 1 &&
                    normalized[id] == plan.quantity && receiving.values.sumOf { it.toLong() } == plan.quantity.toLong()
            val adjustment = when {
                plan != null && id != null && (normalized[id] ?: 0) > plan.quantity ->
                    "I can buy ${numF(plan.quantity)} ${tradeItemName(id)}. Remove " +
                            "${numF(normalized.getValue(id) - plan.quantity)} from your offer."
                receiving.isEmpty() && plan != null && id != null ->
                    "I'm buying up to ${numF(plan.quantity)} ${tradeItemName(id)}. Please add your offer."
                receiving.isEmpty() -> "Please add the item you're selling so I can make an offer."
                else -> tradeSpaceAdjustment(context.entry.player, own, receiving)
            }
            if (valid && adjustment == null && plan != null && id != null) {
                if (finishTradeWith(offer, own, receiving, feedback = feedback,
                    purchaseCosts = mapOf(id to plan.cost),
                    onCompleted = { completeAdvertisement(context, plan) },
                    validate = { BotCashBudget.allowsTrade(bot, normalized, plan.cost) })) return true
            } else feedback.awaitOfferEdit(screen, revision, adjustment ?: "Please offer the exact quantity I quoted.")
        }
    }

    /**
     * Sells one explicitly requested commodity, accepting coins or valued tradeable items. Target changes and
     * both acceptance screens use the captured price and current physical goods, including already offered notes.
     */
    private suspend fun negotiateAdvertisedSale(offer: BotTradeOfferStage, context: Opportunity,
                                                feedback: BotTradeFeedback): Boolean {
        val timer = Stopwatch.createStarted()
        val timing = BotTradeOfferTiming()
        while (true) {
            val screen = bot.overlays[OfferTradeInterface::class] ?: return false
            if (screen.other !== context.entry.player) return false
            if (warnExpiredTrade(screen, feedback)) return false
            if (!awaitPlayerOffer(screen, timer, timing)) continue
            val revision = screen.otherOffer.revision
            val mine = offer.getTradeItems()
            val theirs = offer.getOtherTradeItems()
            val untradeable = theirs.firstOrNull { it.isDynamic || !it.itemDef.isTradeable }
            if (untradeable != null) {
                feedback.awaitOfferEdit(screen, revision, "Please remove ${tradeItemName(untradeable.id)}. It can't be traded.")
                continue
            }
            val own = quantities(mine)
            val receiving = quantities(theirs)
            val plan = advertisedSalePlan(context, receiving, mine)
            if (plan == null) {
                val pricing = checkNotNull(context.pricing)
                val cost = PlayerTradeAdvertisementPayment.cost(context.offer, pricing.quote, 1)
                val message = if (cost != null && advertisedSalePlan(context, emptyMap(), mine) != null)
                    "I need ${numF(cost)} gp in value for one ${tradeItemName(pricing.itemId)}. Please increase your payment."
                else "I don't have any ${tradeItemName(pricing.itemId)} left to sell in this trade."
                feedback.awaitOfferEdit(screen, revision, message)
                continue
            }
            context.plan = plan
            if (!announceAdvertisement(context)) {
                feedback.awaitOfferEdit(screen, revision, "I can't use that advertised price for this offer. Please trade me again for a new quote.")
                continue
            }
            val target = plan.payment
            if (own != target) {
                if (!applyTarget(offer, target) { screen.otherOffer.revision == revision }) {
                    feedback.awaitOfferEdit(screen, revision, "I couldn't put the quoted goods on the trade screen. Please reduce your payment for a smaller trade.")
                }
                continue
            }
            val adjustment = if (receiving.isEmpty())
                "Please offer coins for ${tradeItemName(checkNotNull(context.pricing).itemId)}."
                else tradeSpaceAdjustment(context.entry.player, own, receiving)
            if (adjustment != null) feedback.awaitOfferEdit(screen, revision, adjustment)
            else {
                if (finishTradeWith(offer, own, receiving,
                    feedback = feedback,
                    onCompleted = { completeAdvertisement(context, plan) }) {
                    advertisedSalePlan(context, receiving, mine)?.payment == own
                }) {
                    return true
                }
            }
        }
    }

    /**
     * Applies complete target quantities and accepts only a stable, non-empty exchange.
     *
     * Bot partners share one deterministic plan. Human partners may change quantities during negotiation, so their
     * next target is recomputed from this trip's original stock. Human inactivity is handled after a specific notice.
     */
    private suspend fun negotiate(offer: BotTradeOfferStage, other: Player,
                                  remembered: List<PlayerTradeAdvertisementMarket.Remembered> = emptyList(),
                                  feedback: BotTradeFeedback? = null,
                                  onAdvertisement: (Opportunity) -> Unit = {}): Boolean {
        val partner = (other as? Bot)?.scriptStack?.current() as? TradeBotScript
        val exchange = if (other.isRealBot()) partner?.let { botExchange(it) } ?: return false else null
        val timer = Stopwatch.createStarted()
        val timing = if (other.isRealBot()) null else BotTradeOfferTiming()
        val seen = HashMap<Pair<Map<Int, Int>, Map<Int, Int>>, Int>()
        var lastState: Pair<Map<Int, Int>, Map<Int, Int>>? = null
        var rounds = 0
        while (feedback != null ||
            timer.elapsed().seconds < BotTradeManager.OFFER_WAIT_SECONDS && rounds < MAX_NEGOTIATION_ROUNDS) {
            val screen = bot.overlays[OfferTradeInterface::class] ?: return false
            if (screen.other !== other) return false
            if (feedback != null && warnExpiredTrade(screen, feedback)) return false
            if (feedback != null && !hasOrdinaryTradeStock()) {
                val message = if (buying) "I don't have any coins left to buy your items."
                    else "I don't have any tradeable stock left to sell."
                feedback.awaitResponse(screen, "$message Please trade me again later.") { hasOrdinaryTradeStock() }
                continue
            }
            if (timing != null && !awaitPlayerOffer(screen, timer, timing)) continue
            val revision = screen.otherOffer.revision
            val offered = offer.getTradeItems()
            val own = quantities(offered)
            val receiving = quantities(offer.getOtherTradeItems())
            if (feedback != null && remembered.isNotEmpty()) {
                val commodity = quantities(receiving.toItems(), true).keys.singleOrNull()
                val previousQuote = remembered.lastOrNull { it.pricing?.itemId == commodity }
                if (previousQuote != null && commodity != null) {
                    val context = advertisementCandidate(PlayerTradeAdvertisementMarket.live,
                        previousQuote.entry, previousQuote.offer, remembered = previousQuote, offered = offered,
                        receiving = receiving)
                    if (context == null) {
                        feedback.awaitOfferEdit(screen, revision,
                            "I can't fund the earlier quote for ${tradeItemName(commodity)}. Please offer fewer or ask for a new quote.")
                        continue
                    }
                    context.response = context.market.registry.resume(context.entry, bot)
                    if (context.response == null && context.market.registry.find(other) === context.entry) {
                        waitFor(2.seconds) {
                            context.response = context.market.registry.resume(context.entry, bot)
                            context.response != null || context.market.registry.find(other) !== context.entry
                        }
                        if (context.response == null && context.market.registry.find(other) === context.entry) {
                            feedback.awaitOfferEdit(screen, revision, "That advertised deal is already in use. Please trade me again later.")
                            continue
                        }
                    }
                    onAdvertisement(context)
                    return negotiateAdvertisement(offer, context, feedback)
                }
            }
            val state = own to receiving
            if (feedback == null && state != lastState) {
                lastState = state
                rounds++
                val visits = (seen[state] ?: 0) + 1
                seen[state] = visits
                if (visits > 2) return false
            }
            val purchase = if (exchange == null && buying) playerPurchase(receiving) else null
            val target = exchange?.first ?: purchase?.payment ?: playerSaleTarget(receiving)
            if (own != target) {
                if (!applyTarget(offer, target) { timing == null || screen.otherOffer.revision == revision }) {
                    if (feedback == null) return false
                    val message = if (buying) "I couldn't put my payment on the trade screen. Please offer fewer items."
                        else "I couldn't put my stock on the trade screen. Please reduce your payment for a smaller trade."
                    feedback.awaitOfferEdit(screen, revision, message)
                }
                continue
            }
            val valid = own.isNotEmpty() && receiving.isNotEmpty() && (exchange == null || receiving == exchange.second)
            val adjustment = if (exchange == null) humanTradeAdjustment(other, own, receiving, purchase) else null
            if (valid && adjustment == null) {
                if (finishTradeWith(offer, own, receiving, feedback = feedback,
                        purchaseCosts = purchase?.costs.orEmpty(),
                        validate = { purchase == null || equipmentPaymentAllowed(purchase.gear) })) return true
            } else if (feedback != null) {
                val message = adjustment ?: "Please offer coins or an item I can buy so I can make an offer."
                feedback.awaitOfferEdit(screen, revision, message)
            }
            if (feedback != null) continue
            if (bot.overlays[OfferTradeInterface::class] !== screen) return false
            waitFor(2.seconds) {
                bot.overlays[OfferTradeInterface::class] !== screen ||
                        quantities(offer.getTradeItems()) != own || quantities(offer.getOtherTradeItems()) != receiving
            }
        }
        bot.log("Trade negotiation expired or stopped making progress.")
        return false
    }

    private suspend fun BotTradeFeedback.awaitOfferEdit(screen: OfferTradeInterface, revision: Long, text: String) {
        awaitResponse(screen, text) { screen.otherOffer.revision != revision }
    }

    private fun tradeDeadlineProblem(): String? = when {
        purchaseExpired() -> "My purchase request expired."
        ordinaryVisit && visitBudget.expired(System.currentTimeMillis()) -> "My market visit has ended."
        else -> null
    }

    private suspend fun warnExpiredTrade(screen: OfferTradeInterface, feedback: BotTradeFeedback): Boolean {
        val reason = tradeDeadlineProblem() ?: return false
        feedback.awaitResponse(screen, "$reason Please trade me again later.") { false }
        return true
    }

    /**
     * Explains the next player action using this attempt's actual desired quantities and stable quotes.
     */
    private fun humanTradeAdjustment(other: Player, own: Map<Int, Int>, receiving: Map<Int, Int>,
                                     purchase: PlayerPurchase?): String? {
        if (receiving.isEmpty()) {
            return if (purchase != null) {
                val id = purchase.quantities.keys.firstOrNull() ?: return "Please offer what you're selling."
                "I'm looking for ${tradeItemName(id)}. Please add your offer."
            } else "I'm selling my displayed stock. Please offer coins or useful items."
        }
        if (purchase != null) {
            val received = quantities(receiving.toItems(), true)
            val unavailable = received.keys.firstOrNull { !playerMaySell(it) }
            if (unavailable != null) return "I can't buy ${tradeItemName(unavailable)}. Please remove it."
            if (received.values.sumOf { it.toLong() } < receiving.values.sumOf { it.toLong() })
                return "Please split that stack across smaller trades."
            val excessive = received.entries.firstOrNull { it.value > (purchase.quantities[it.key] ?: 0) }
            if (excessive != null) {
                val amount = purchase.quantities[excessive.key] ?: 0
                if (amount == 0) {
                    val id = excessive.key
                    val group = purchaseGroup(id)
                    val unneeded = equipmentLimit(id, 1) == 0 ||
                        group != null && purchase.quantities.keys.any { it != id && purchaseGroup(it) == group }
                    return if (unneeded) "I don't need ${tradeItemName(id)} in this offer. Please remove it."
                        else "I can't afford ${tradeItemName(id)} in this offer. Please remove it."
                }
                return "I can buy up to ${numF(amount)} ${tradeItemName(excessive.key)}. " +
                        "Remove ${numF(excessive.value - amount)} from your offer."
            }
        } else if (own.isEmpty()) {
            val minimum = offering.filter { carriedOffer.keys.any { id -> unnotedId(id) == it.item.id } }
                .minByOrNull { it.price }
                ?: return "I don't have any of that stock left to sell. Please trade me again later."
            val cost = "${numF(minimum.price)} gp for one ${tradeItemName(minimum.item.id)}"
            return if (playerPaymentValue(receiving) <= 0) {
                val goods = tradeItemName(receiving.keys.first())
                "I can't use $goods as payment. Please offer $cost."
            } else "Your offer doesn't cover one item. Please offer at least $cost in value."
        }
        return tradeSpaceAdjustment(other, own, receiving)
    }

    /**
     * Acknowledges matching stock before asking the player to remove unrelated commodities.
     * Quantities include both bank notes and ordinary items under the same base id.
     */
    private fun buyingCommodityAdjustment(id: Int, received: Map<Int, Int>): String {
        val amount = received[id] ?: 0
        val name = tradeItemName(id)
        val notes = itemDef(id).notedId.isPresent
        return if (amount > 0)
            "I count ${numF(amount)} $name${if (notes) ", including notes" else ""}. Remove the other item types."
        else "Please offer $name${if (notes) " or its bank notes" else ""}, and remove the other item types."
    }

    /**
     * Both native acceptance checks must have space after offered stock has left the inventories.
     */
    private fun tradeSpaceAdjustment(other: Player, own: Map<Int, Int>, receiving: Map<Int, Int>): String? = when {
        !other.inventory.hasSpaceForAll(own.toItems()) ->
            "You don't have room for my offer. Reduce your offer for a smaller trade, or free some inventory space."
        !bot.inventory.hasSpaceForAll(receiving.toItems()) ->
            "I don't have room for those items. Please offer bank notes or fewer items."
        else -> null
    }

    /**
     * Keeps complete quantity instructions short enough for the client's directed trade-notice packet.
     */
    private fun tradeItemName(id: Int): String = itemDef(unnotedId(id)).name.take(40)

    /**
     * Waits for the player's initial opportunity or a quiet period after their latest native offer edit.
     * The enclosing negotiation retains its overall deadline while edits restart only this shorter wait.
     */
    private suspend fun awaitPlayerOffer(screen: OfferTradeInterface, timer: Stopwatch,
                                         timing: BotTradeOfferTiming): Boolean {
        if (timing.ready(screen.otherOffer.revision, timer.elapsed().toMillis())) return true
        waitFor(2.seconds) {
            bot.overlays[OfferTradeInterface::class] !== screen ||
                    timing.ready(screen.otherOffer.revision, timer.elapsed().toMillis())
        }
        return bot.overlays[OfferTradeInterface::class] === screen &&
                timing.ready(screen.otherOffer.revision, timer.elapsed().toMillis())
    }

    /**
     * Builds both sides of a bot exchange, bounded by stock, demand, and the buyer's payment basket.
     *
     * Sale goods use the seller's asking prices and barter payments use the buyer's surplus-sale quotes.
     * Normalized ids are used for matching; both resulting baskets use their actual carried note ids.
     */
    private fun botExchange(other: TradeBotScript): Pair<Map<Int, Int>, Map<Int, Int>>? {
        return planExchange(other, carriedOffer, other.carriedOffer)
    }

    /**
     * Uses the same unit quotes for projected ownership and actual prepared customer stock.
     */
    private fun planExchange(other: TradeBotScript, ownStock: Map<Int, Int>, otherStock: Map<Int, Int>):
            Pair<Map<Int, Int>, Map<Int, Int>>? {
        if (buying == other.buying) return null
        val buyer = if (buying) this else other
        val seller = if (buying) other else this
        if (seller.fundedSale != null && buyer.purpose != BotTradePurpose.BUY) return null
        if (seller.fundedSale?.minedFireEssence == true && buyer.fundedRune == null) return null
        val asks = seller.prices(seller.offering)
        val saleStock = if (seller === this) ownStock else otherStock
        val payingStock = if (buyer === this) ownStock else otherStock
        val stock = seller.quantities(saleStock.toItems(), true)
            .filter { (id, amount) -> seller.hasExchangeStock(id, amount) }
        if (stock.isEmpty()) return null
        val payment = buyer.quantities(payingStock.toItems(), true).toMutableMap()
        val paymentPrices = buyer.prices(buyer.offering).toMutableMap()
        if (seller.merchantSelling) {
            for (id in payment.keys.filter { it != COINS }) {
                val wanted = seller.personalDemand(id)
                paymentPrices[id] = if (wanted > 0) {
                    // One exchange uses a single unit price; surplus copies can be resold on a later visit.
                    payment[id] = minOf(payment.getValue(id), wanted)
                    seller.wantedBarterPrice(id)
                } else seller.resalePrice(id)
            }
        }
        fun select(demand: List<BotTradeItem>): Pair<Map<Int, Int>, Map<Int, Int>>? {
            val current = demand.filter { it.item.id in stock }.mapNotNull { buyer.productionPurchaseQuote(it) }
            val hasProduction = current.any { BotTradeIntentions.productionLimit(buyer.bot, it.item.id) != null }
            val coinOnly = hasProduction || seller.fundedSale != null
            val funding = if (coinOnly) payment.filterKeys { it == COINS } else payment
            val availablePayment = buyer.offering.mapNotNull { quote ->
                val count = funding[quote.item.id] ?: return@mapNotNull null
                BotTradeItem(Item(quote.item.id, count), quote.price, quote.purpose, buyer.bot)
            }
            val affordable = if (coinOnly) BotTradeManager.affordablePurchases(current, availablePayment) else current
            val quantities = buyer.quantities(affordable.map { it.item }, true).toMutableMap()
            val bids = buyer.prices(affordable).toMutableMap()
            if (buyer.purpose == BotTradePurpose.MERCHANT_BUY) {
                for (id in quantities.keys.filter { it in buyer.actionableWants }) {
                    val wanted = buyer.personalDemand(id)
                    if (wanted > 0) quantities[id] = minOf(quantities.getValue(id), wanted)
                    else bids[id] = buyer.resalePrice(id)
                }
            }
            if (BotMerchantCapital.active(buyer.bot) && buyer.purchaseTarget == null) {
                for (id in quantities.keys.toList()) {
                    if (buyer.personalDemand(id) > 0) continue
                    val amount = minOf(quantities.getValue(id), stock[id] ?: 0)
                    val limit = BotMerchantProceeds.ceiling(buyer.bot, id, amount, bids[id] ?: 0L)
                    if (limit < 1L) { quantities.remove(id); bids.remove(id) } else bids[id] = limit
                }
            }
            return TradeBasket.exchange(stock, quantities, asks, bids, funding, paymentPrices, seller.salePriority())
        }
        var selected = select(buyer.expected)
        if (selected == null && buyer.purpose == BotTradePurpose.MERCHANT_BUY) {
            selected = select(buyer.merchantAlternatives(stock, payingStock))
        } else if (selected == null && buyer.purpose == BotTradePurpose.BUY && buyer.purchaseTarget == null) {
            val temptations = seller.offering.filter {
                it.item.id in stock && (BotSeasonalItems.isCollectible(it.item.id) || BotEquipmentPreferences.isCosmetic(it.item.id))
            }.sortedWith(compareByDescending<BotTradeItem> { BotSeasonalItems.isCollectible(it.item.id) }
                    .thenByDescending { BotEquipmentPreferences.prefers(buyer.bot, it.item.id) }
                    .thenByDescending { it.totalPrice() })
            for (temptation in temptations) {
                val quote = buyer.cosmeticQuote(temptation.item.id, payingStock) ?: continue
                selected = select(listOf(quote))
                if (selected != null) break
            }
        }
        val exchange = selected ?: return null
        val goods = seller.carriedQuantities(exchange.first, saleStock)
        val paid = buyer.carriedQuantities(exchange.second, payingStock)
        return if (buying) paid to goods else goods to paid
    }

    /**
     * Selects the carried sale stock covered by the player's offer.
     */
    private fun playerSaleTarget(receiving: Map<Int, Int>): Map<Int, Int> {
        val stock = humanSaleStock()
        if (receiving.isEmpty()) return stock
        val value = playerPaymentValue(receiving)
        return carriedQuantities(TradeBasket.select(quantities(stock.toItems(), true), prices(offering), value,
            salePriority()), stock)
    }

    /**
     * Keeps merchant sale priority consistent for both participants and for partial human purchases.
     */
    private fun salePriority(): List<Int> =
        if (merchantSelling) offering.map { it.item.id } else emptyList()

    /**
     * Extends an autonomous merchant's existing shopping list with stock a bot partner actually offers.
     */
    private fun merchantAlternatives(receiving: Map<Int, Int>, paymentStock: Map<Int, Int>): List<BotTradeItem> {
        if (purchaseTarget != null) return expected
        val primary = expected.map { it.item.id }.toSet()
        return expected + quantities(receiving.toItems(), true).keys.filter { it !in primary }
            .mapNotNull { merchantQuote(it, paymentStock) }
    }

    /**
     * Captures one affordable quote for a cosmetic the bot does not already own.
     */
    private fun cosmeticQuote(id: Int, paymentStock: Map<Int, Int> = carriedOffer): BotTradeItem? {
        val seasonal = BotSeasonalItems.isCollectible(id)
        val target = if (seasonal) BotSeasonalItems.reserve(bot, id) else 1
        if (purchaseTarget != null || (!seasonal && !BotEquipmentPreferences.isCosmetic(id)) ||
            !itemDef(id).isTradeable || bot.totalItemAmount(id) >= target) return null
        val guide = if (seasonal) BotMerchantValuation.peekGuide(bot.world, id) else world.economy.getPrice(id)
        if (guide <= 0) return null
        val quote = cosmeticQuotes.getOrPut(id) {
            val ceiling = if (seasonal) Int.MAX_VALUE.toLong() else Long.MAX_VALUE
            BotTradeItem(Item(id, 1), BotMarketExperience.buy(bot, id,
                BotMerchantValuation.cosmeticBuy(bot, id, guide), ceiling), BotTradePurpose.BUY, bot)
        }
        val wallet = TradeBasket.value(quantities(paymentStock.toItems(), true), prices(offering))
        return quote.takeIf { it.price <= wallet }
    }

    /**
     * A merchant's broad buying advertisement also covers tradeable stock without existing market history.
     */
    private fun merchantQuote(id: Int, paymentStock: Map<Int, Int>): BotTradeItem? {
        if (id == COINS || !itemDef(id).isTradeable) return null
        val resale = BotMerchantSpecialty.accepts(bot, id)
        val personal = merchantPersonalDemand(id)
        val demand = if (personal > 0) personal else if (resale) Int.MAX_VALUE else 0
        if (demand <= 0) return null
        val quote = merchantQuotes.getOrPut(id) {
            val price = merchantPriceSnapshot().buy(id, BotMerchantValuation.peekGuide(id),
                personal > 0, tradePrice)
            BotTradeItem(Item(id, demand), price, BotTradePurpose.MERCHANT_BUY, bot)
        }
        val carried = quantities(paymentStock.toItems(), true)
        val payment = offering.mapNotNull {
            val amount = carried[it.item.id] ?: return@mapNotNull null
            BotTradeItem(Item(it.item.id, amount), it.price, it.purpose, bot)
        }
        val capital = if (BotMerchantCapital.active(bot)) BotMerchantCapital.snapshot(bot) else null
        val quantity = capital?.quantity(id, demand, quote.price) ?: demand
        val price = if (personalDemand(id) > 0) quote.price else BotMerchantProceeds.ceiling(bot, id, quantity, quote.price)
        if (quantity < 1 || price < 1L) return null
        val current = productionPurchaseQuote(BotTradeItem(Item(id, quantity), price, quote.purpose, bot)) ?: return null
        return BotTradeManager.affordablePurchases(listOf(current), payment).firstOrNull()
    }

    /**
     * Specialists may still acquire their actual activity inputs and prepared personal upgrades, independently of
     * their resale category. Broad default buying ceilings do not turn every specialty into a general merchant.
     */
    private fun merchantPersonalDemand(id: Int): Int {
        if (BotReusableItems.isReusable(id)) return if (bot.canUseWantedItem(id))
            BotUtilityPurchases.deficit(bot, id) else 0
        val wanted = BotTradeIntentions.supplyDemand(bot, id) ?: actionableWants[id] ?: return 0
        if (!bot.canUseWantedItem(id)) return 0
        return (wanted.target.toLong() - bot.totalItemAmount(id)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Reuses a single resale valuation snapshot for every incoming item during this banking trip.
     */
    private fun merchantPriceSnapshot(): BotMerchantValuation.Quotes =
        merchantValuation ?: BotMerchantValuation.snapshot(bot).also { merchantValuation = it }

    /**
     * Captures a finite goal's identity when quoting, so an expired or replaced goal cannot reuse that quote.
     */
    private fun productionPurchaseQuote(quote: BotTradeItem, offeredCoins: Long = 0L): BotTradeItem? {
        val limit = BotTradeIntentions.productionLimit(bot, quote.item.id)
        if (limit == null) return quote.takeUnless { quote.item.id in productionQuotedIds }
            ?.let(BotUtilityPurchases::constrain)?.let(BotPotionDemand::constrain)?.let { foodPurchaseQuote(it, offeredCoins) }
        if (productionQuoteExpiries[quote.item.id]?.let { it != limit.expires } == true) return null
        if (productionQuoteOwners[quote.item.id]?.let { it !== limit.identity } == true) return null
        productionQuotedIds += quote.item.id
        productionQuoteExpiries[quote.item.id] = limit.expires
        productionQuoteOwners[quote.item.id] = limit.identity
        return BotTradeManager.capProductionPurchase(quote, offeredCoins)
    }

    /**
     * Keeps a generated food quote tied to its current activity instead of promoting it to a literal target.
     */
    private fun foodPurchaseQuote(quote: BotTradeItem, offeredCoins: Long): BotTradeItem? {
        val id = quote.item.id
        if (foodQuoteIdentities[id]?.let { it != BotFoodDemand.identity(bot) } == true) return null
        if (BotFoodDemand.handles(bot, id))
            foodQuoteIdentities.putIfAbsent(id, BotFoodDemand.identity(bot) ?: return null)
        return BotFoodDemand.constrain(quote, offeredCoins)
    }

    /**
     * Counts physical coins in the inventory and in escrow on this bot's offer screen.
     */
    private fun playerCoins(offered: Collection<Item> =
        bot.overlays[OfferTradeInterface::class]?.items?.filterNotNull().orEmpty()): Int =
        currentAdvertisementFunding(mapOf(COINS to Int.MAX_VALUE), offered)[COINS] ?: 0

    /**
     * Bounds ordinary direct sales to this trip's tradeable stock, including items already on the offer screen.
     */
    private fun humanSaleStock(offered: Collection<Item> =
        bot.overlays[OfferTradeInterface::class]?.items?.filterNotNull().orEmpty()): Map<Int, Int> {
        val stock = currentAdvertisementFunding(carriedOffer, offered)
        return if (reactiveBuyer == null) nativeSaleStock(stock) else stock
    }

    /**
     * Tests each commodity once while preserving the physical ids used to place trade offers.
     */
    private fun nativeSaleStock(stock: Map<Int, Int>): Map<Int, Int> {
        val eligible = quantities(stock.toItems(), true).filter { (id, amount) -> hasExchangeStock(id, amount) }
        return stock.filterKeys { unnotedId(it) in eligible }
    }

    private fun hasExchangeStock(id: Int, amount: Int): Boolean {
        if (ordinaryVisit && amount >= BotSupplyLots.MIN_LOT && BotSupplyLots.isSupply(id) &&
            BotTradeManager.canSellAsStack(itemDef(id))) return true
        val sale = fundedSale
        if (sale == null || sale.advertiseStock || sale.guard.itemId != id)
            return BotTradeManager.hasNativeSaleStock(bot, id, amount)
        val price = maxOf(sale.guard.minimumPrice, sale.quotedPrice)
        return amount > 0 && price * amount >= BotTradeManager.MINIMUM_OFFER_VALUE
    }

    private fun hasOrdinaryTradeStock(): Boolean =
        if (buying) playerCoins() > 0 else humanSaleStock().isNotEmpty()

    private data class DirectBuyQuotes(val primary: BotTradeItem, val urgent: List<BotTradeItem>)

    /**
     * Finds the first funded quote and up to two funded urgent quotes in the same pass.
     * Both the advertised price and the offer-screen bid must fit the carried coins.
     */
    private fun fundedDirectBuyQuotes(includeUrgent: Boolean = false): DirectBuyQuotes? {
        if (expected.isEmpty()) return null
        val carriedCoins = minOf(playerCoins(), remainingPurchaseCoins ?: Int.MAX_VALUE).toLong()
        if (carriedCoins == 0L) return null
        val stagedCoins = bot.overlays[OfferTradeInterface::class]?.items?.filterNotNull()
            ?.let { quantities(it)[COINS]?.toLong() } ?: 0L
        val optionalCoins = minOf(carriedCoins, BotCashBudget.optionalCoins(bot, stagedCoins))
        var primary: BotTradeItem? = null
        val urgent = ArrayList<BotTradeItem>(2)
        for (quote in expected) {
            val id = quote.item.id
            val urgentQuote = includeUrgent && actionableWants[id]?.priority == WantedItemPriority.URGENT
            if (primary != null && !urgentQuote) continue
            val coins = if (BotCashBudget.essentialQuantity(bot, id) > 0) carriedCoins else optionalCoins
            if (quote.item.amount <= 0 || quote.price !in 1L..coins || !playerMaySell(id) ||
                playerUnitBid(id, playerWantedQuantity(id) > 0) !in 1L..coins) continue
            if (primary == null) primary = quote
            if (urgentQuote) urgent += quote
            if (!includeUrgent || urgent.size == 2) break
        }
        return primary?.let { DirectBuyQuotes(it, urgent) }
    }

    /**
     * Requires enough cash for one unit before opening a direct purchase. A previously communicated sale
     * can use its own captured terms, which may be cheaper than this bot's public bid.
     */
    private fun canStartOrdinaryHumanTrade(other: Player): Boolean {
        if (!buying) return hasOrdinaryTradeStock()
        if (fundedDirectBuyQuotes() != null) return true
        val market = PlayerTradeAdvertisementMarket.live
        return market.rememberedOffers(this, other).any { remembered ->
            remembered.offer.direction == PlayerTradeAdvertisement.Direction.SELL &&
                advertisementCandidate(market, remembered.entry, remembered.offer, remembered = remembered)?.plan != null
        }
    }

    /**
     * One piece bought to fill an equipment need at the agreed personal price.
     *
     * @author lare96
     */
    private data class EquipmentPayment(val key: String, val coins: Long)

    /**
     * Quantities the bot can afford from the offered basket and their costs in coins.
     *
     * @author lare96
     */
    private data class PlayerPurchase(val quantities: Map<Int, Int>, val costs: Map<Int, Long>,
                                      val gear: Map<Int, EquipmentPayment>) {
        val payment: Map<Int, Int>
            get() = if (costs.isEmpty()) emptyMap() else mapOf(COINS to costs.values.sum().toInt())
    }

    /**
     * Funds one personal copy for each equipment slot and values additional quantities at the surplus bid.
     * Plans only what [purchaseAllowed] accepts: one copy of grouped equipment, one item per equipment group,
     * and coins above the [BotCashBudget] reserve unless the reserve funds a single essential item. Never plans
     * more than the coins left for this trip in [remainingPurchaseCoins].
     */
    private fun playerPurchase(receiving: Map<Int, Int>): PlayerPurchase {
        val goods = if (receiving.isEmpty()) {
            val id = expected.firstOrNull()?.item?.id
            if (id == null) emptyMap() else mapOf(id to playerWantedQuantity(id))
        } else quantities(receiving.toItems(), true)
        val offered = bot.overlays[OfferTradeInterface::class]?.items?.filterNotNull().orEmpty()
        val held = minOf(playerCoins(offered), remainingPurchaseCoins ?: Int.MAX_VALUE).toLong()
        val staged = offered.filter { it.id == COINS && !it.isDynamic }.sumOf { it.amount.toLong() }
        val budget = minOf(held, BotCashBudget.optionalCoins(bot, staged))
        val purchase = playerPurchase(goods, budget)
        val id = goods.keys.singleOrNull() ?: return purchase
        val bought = purchase.quantities[id] ?: 0
        if (budget == held || bought >= goods.getValue(id)) return purchase
        val essential = BotCashBudget.essentialQuantity(bot, id)
        return if (essential > bought) playerPurchase(mapOf(id to minOf(goods.getValue(id), essential)), held)
            else purchase
    }

    private fun playerPurchase(goods: Map<Int, Int>, available: Long): PlayerPurchase {
        var coins = available
        val selected = LinkedHashMap<Int, Int>()
        val costs = LinkedHashMap<Int, Long>()
        val gear = LinkedHashMap<Int, EquipmentPayment>()
        val equipmentSlots = HashSet<String>()
        val groups = HashSet<Int>()
        var equipmentCoins: Long? = null
        for ((id, offered) in goods) {
            if (coins == 0L) break
            if (offered <= 0 || !playerMaySell(id)) continue
            val amount = equipmentLimit(id, offered)
            val group = purchaseGroup(id)
            if (amount == 0 || group != null && group in groups) continue
            val personal = playerWantedQuantity(id)
            val need = if (personal > 0) BotGearDemand.equipmentNeed(bot, id) else null
            val needed = if (need?.key in equipmentSlots) 0 else minOf(amount, personal)
            val wantedPrice = if (needed == 0) 1L else playerWantedBid(id)
            if (wantedPrice <= 0L) continue
            val personalCash = if (need != null && needed > 0)
                minOf(coins, equipmentCoins ?: BotGearDemand.equipmentAllowance(bot).toLong()) else coins
            val wanted = minOf(needed.toLong(), personalCash / wantedPrice).toInt()
            val wantedCost = wanted * wantedPrice
            if (need != null && wanted > 0) {
                equipmentSlots.add(need.key)
                equipmentCoins = personalCash - wantedCost
                gear[id] = EquipmentPayment(need.key, wantedCost)
            }
            val surplusPrice = if (amount > needed) playerSurplusBid(id) else 1L
            val surplus = if (wanted == needed)
                minOf((amount - needed).toLong(), (coins - wantedCost) / surplusPrice).toInt() else 0
            val cost = wantedCost + surplus * surplusPrice
            if (cost > 0L) {
                selected[id] = wanted + surplus
                costs[id] = cost
                coins -= cost
                group?.let(groups::add)
            }
        }
        return PlayerPurchase(selected, costs, gear)
    }

    /**
     * Caps grouped equipment at the single copy [BotTradeBuyingPolicy.allowsEquipmentPurchase] permits.
     */
    private fun equipmentLimit(id: Int, amount: Int): Int = when {
        !equipable(id) -> amount
        BotTradeBuyingPolicy.allowsEquipmentPurchase(bot, id, amount) -> amount
        BotTradeBuyingPolicy.allowsEquipmentPurchase(bot, id, 1) -> 1
        else -> 0
    }

    /**
     * The equipment group an item fills. One purchase takes at most one item from each group.
     */
    private fun purchaseGroup(id: Int): Int? = if (!equipable(id)) null else
        BotTradeBuyingPolicy.groupKey(bot, id)?.takeIf {
            BotGearDemand.forItem(bot, id)?.key?.startsWith("gear:") == true ||
                BotTradeBuyingPolicy.isGroupedEquipment(bot, id)
        }

    /**
     * Every [engine.bot.gear.BotGearSelector] candidate has an equipment definition, so other items skip the gear tables.
     */
    private fun equipable(id: Int): Boolean = EquipmentDefinition.ALL.get(id).isPresent

    private fun equipmentPaymentAllowed(payments: Map<Int, EquipmentPayment>): Boolean =
        payments.isEmpty() || payments.values.sumOf { it.coins } <= BotGearDemand.equipmentAllowance(bot) &&
            payments.all { (id, payment) ->
                BotGearDemand.equipmentNeed(bot, id)?.key == payment.key &&
                    payment.coins <= BotGearDemand.priceCeiling(bot, id)
            }

    private fun playerMaySell(id: Int): Boolean =
        id != COINS && ItemDefinition.ALL.get(id).map { it.isTradeable }.orElse(false)

    private fun playerUnitBid(id: Int, wanted: Boolean): Long =
        if (wanted) playerWantedBid(id) else playerSurplusBid(id)

    private fun playerWantedBid(id: Int): Long =
        if (BotGearDemand.equipmentNeed(bot, id) != null) equipmentBid(id) else ordinaryWantedBid(id)

    private fun ordinaryWantedBid(id: Int): Long =
        if (purchaseTarget?.id == id && purchasePrice > 0L) purchasePrice
        else (expected.firstOrNull { purpose == BotTradePurpose.BUY && it.item.id == id }?.price
            ?: wantedBarterPrice(id)).coerceAtLeast(1)

    /**
     * Applies source and spending limits for a meaningful improvement. A priced offer can make a cheaper buy feasible.
     */
    private fun equipmentBid(id: Int, asking: Long? = null): Long {
        val limit = BotGearDemand.priceCeiling(bot, id)
        val guide = world.economy.getPrice(id).coerceAtLeast(1)
        val reference = BotGearDemand.sourcePrice(bot, id, limit.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) ?: guide
        val normal = ordinaryWantedBid(id)
        return if (minOf(reference, normal, asking ?: Long.MAX_VALUE) <= limit) minOf(normal, limit) else 0L
    }

    private fun playerSurplusBid(id: Int): Long = playerSurplusBids.getOrPut(id) {
        PlayerTradeAdvertisementPolicy.surplusBid(world.economy.getPrice(id), advertisementProfile)
    }

    /**
     * Values tradeable player barter by the same current personal and surplus policies as a cash purchase.
     */
    private fun playerPaymentValue(receiving: Map<Int, Int>): Long {
        val equipmentSlots = HashSet<String>()
        var equipmentCoins: Long? = null
        return quantities(receiving.toItems(), true).entries.fold(0L) { total, (id, amount) ->
            if (id == COINS) return@fold LongMath.saturatedAdd(total, amount.toLong())
            if (!playerMaySell(id)) return@fold total
            var wanted = minOf(amount, playerWantedQuantity(id))
            val need = if (wanted > 0) BotGearDemand.equipmentNeed(bot, id) else null
            val price = if (wanted > 0) playerWantedBid(id) else 0L
            if (need != null) {
                val available = equipmentCoins ?: BotGearDemand.equipmentAllowance(bot).toLong()
                if (price <= 0L || price > available || !equipmentSlots.add(need.key)) wanted = 0
                equipmentCoins = available - (price * wanted)
            }
            val personal = LongMath.saturatedMultiply(wanted.toLong(), price)
            val surplus = if (wanted < amount) LongMath.saturatedMultiply((amount - wanted).toLong(),
                playerSurplusBid(id)) else 0L
            LongMath.saturatedAdd(total, LongMath.saturatedAdd(personal, surplus))
        }
    }

    /**
     * Caps personal-use pricing at the outstanding ownership target, including owned notes.
     */
    private fun personalDemand(id: Int): Int {
        if (id == COINS) return 0
        if (BotReusableItems.isReusable(id)) return if (bot.canUseWantedItem(id))
            BotUtilityPurchases.deficit(bot, id) else 0
        return actionableWants[id]?.let {
            (it.target.toLong() - bot.totalItemAmount(id)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        } ?: 0
    }

    /**
     * Keeps normal wanted-item quotes stable while the player revises quantities.
     */
    private fun wantedBarterPrice(id: Int): Long = wantedBarterPrices.getOrPut(id) {
        val guide = BotMerchantValuation.peekGuide(id)
        if (BotSeasonalItems.isCollectible(id) || BotEquipmentPreferences.isCosmetic(id))
            BotMerchantValuation.cosmeticBuy(bot, id, guide)
        else BotMarketExperience.buy(bot, id, tradePrice.applyBuy(guide))
    }

    /**
     * Applies the merchant's stable resale bid only to quantities without a personal use.
     */
    private fun resalePrice(id: Int): Long = barterPrices.getOrPut(id) {
        merchantPriceSnapshot().buy(id, BotMerchantValuation.peekGuide(id))
    }

    /** Returns selected normalized quantities using the exact physical ids carried for the current trip. */
    private fun carriedQuantities(selected: Map<Int, Int>, stock: Map<Int, Int> = carriedOffer): Map<Int, Int> {
        val remaining = selected.toMutableMap()
        val result = linkedMapOf<Int, Int>()
        val carried = if (merchantSelling) stock else stock.toSortedMap()
        for ((id, amount) in carried) {
            val base = unnotedId(id)
            val take = minOf(amount, remaining[base] ?: 0)
            if (take > 0) {
                result[id] = take
                remaining[base] = remaining.getValue(base) - take
            }
        }
        return result
    }

    /** Removes excess quantities before adding only the positive difference to the target. */
    private suspend fun applyTarget(offer: BotTradeOfferStage, target: Map<Int, Int>,
                                    validate: () -> Boolean = { true }): Boolean {
        for ((id, amount) in quantities(offer.getTradeItems())) {
            if (!validate()) return false
            val remove = amount - (target[id] ?: 0)
            if (remove > 0 && !offer.remove(Item(id, remove))) return false
        }
        for ((id, amount) in target) {
            if (!validate()) return false
            val add = amount - (quantities(offer.getTradeItems())[id] ?: 0)
            if (add > 0 && !offer.offer(Item(id, add))) return false
        }
        return validate() && quantities(offer.getTradeItems()) == target
    }

    /** Validates the original participants and both accepted baskets before each acceptance click. */
    private suspend fun finishTradeWith(offer: BotTradeOfferStage, own: Map<Int, Int>, receiving: Map<Int, Int>,
                                        onCompleted: () -> Unit = {},
                                        feedback: BotTradeFeedback? = null,
                                        purchaseCosts: Map<Int, Long> = emptyMap(),
                                        validate: () -> Boolean = { true }): Boolean {
        val original = bot.overlays[OfferTradeInterface::class] ?: return false
        val ownRevision = original.revision
        val otherRevision = original.otherOffer.revision
        val mine = own.toItems()
        val theirs = receiving.toItems()
        fun sameBasket() = original.revision == ownRevision && original.otherOffer.revision == otherRevision
        fun unchanged() = tradeDeadlineProblem() == null && sameBasket() &&
                bot.inventory.hasSpaceForAll(theirs) && offer.other.inventory.hasSpaceForAll(mine) &&
                BotTradeManager.outgoingAllowed(bot, mine, fundedSale?.takeIf { it.minedFireEssence }?.retained) &&
                supplyTradeAllowed(own, receiving) &&
                BotMerchantCapital.allows(bot, mine, theirs) && meetsFundedSaleTerms(own, receiving) && validate()
        fun project(data: PlayerData) {
            fundedRune?.projectNativePurchase(data, (own[COINS] ?: 0).toLong())
            fundedSale?.takeIf { it.waitForBuyer }?.let {
                it.projectNativeSale(data, quantities(mine, true).getValue(it.guard.itemId))
            }
        }
        if (feedback != null) {
            val productionSpending = purchaseCosts.mapNotNull { (id, cost) ->
                BotTradeIntentions.productionLimit(bot, id)?.let { Triple(id, cost, it.identity) }
            }
            return finishHumanTrade(original, feedback, ::sameBasket, {
                humanTradeBlocker(offer.other, own, receiving, mine, theirs, validate)
            }, project = ::project, settle = {
                settleNativeTrade(own, receiving, autonomous = false)
                BotFriendships.traded(bot, offer.other)
                for ((id, cost, owner) in productionSpending) {
                    BotTradeIntentions.recordProductionPurchase(bot, id, cost, owner)
                }
                onCompleted()
            })
        }
        original.guardNativeTrade(validate = {
            bot.scriptStack.current() === this && unchanged()
        }, settle = {
            settleNativeTrade(own, receiving)
            BotFriendships.traded(bot, offer.other)
            onCompleted()
        }, project = ::project)
        val confirm = offer.offerAndAwait {
            quantities(offer.getTradeItems()) == own && quantities(offer.getOtherTradeItems()) == receiving && unchanged()
        } ?: return false
        val screen = bot.overlays[ConfirmTradeInterface::class] ?: return false
        val otherScreen = offer.other.overlays[ConfirmTradeInterface::class] ?: return false
        if (screen.offer.other !== offer.other || otherScreen.offer.other !== bot ||
            quantities(screen.offer.items.filterNotNull()) != own ||
            quantities(otherScreen.offer.items.filterNotNull()) != receiving || !unchanged()) return false
        return confirm.confirmAndAwait()
    }

    /**
     * An acceptance failure and the action a player can take while the offer is still editable.
     *
     * @author lare96
     */
    private data class TradeBlocker(val reason: String, val adjustment: String)

    private fun meetsFundedSaleTerms(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        val sale = fundedSale ?: return true
        val selected = quantities(own.toItems(), true)
        val id = sale.guard.itemId
        val amount = selected[id] ?: return false
        return selected.size == 1 && amount in 1..sale.remaining && receiving.size == 1 &&
            (receiving[COINS] ?: 0).toLong() >= amount * sale.guard.minimumPrice &&
            BotTradeManager.transferableAmount(bot, id) >= sale.retained
    }

    private fun humanTradeBlocker(other: Player, own: Map<Int, Int>, receiving: Map<Int, Int>,
                                  mine: List<Item>, theirs: List<Item>,
                                  validate: () -> Boolean): TradeBlocker? {
        tradeDeadlineProblem()?.let { return TradeBlocker(it, "Please trade me again later.") }
        if (!other.inventory.hasSpaceForAll(mine))
            return TradeBlocker("You don't have room for my offer.", "Free inventory space or make a smaller trade.")
        if (!bot.inventory.hasSpaceForAll(theirs))
            return TradeBlocker("I don't have room for your offer.", "Please offer fewer items or use bank notes.")
        if (!BotTradeManager.outgoingAllowed(bot, mine))
            return TradeBlocker("I need to keep some of the ${tradeItemName(mine.first().id)} I offered.",
                "Please reduce your payment for a smaller trade.")
        if (!meetsFundedSaleTerms(own, receiving))
            return TradeBlocker("I can only sell this batch for coins at the agreed price.",
                "Please offer coins for this sale.")
        if (!purchaseAllowed(own, receiving) || !validate()) return TradeBlocker("My stock or funds for this offer have changed.",
            "Please adjust the offer or trade me again.")
        return null
    }

    /**
     * Applies native acceptance on the game thread while the validated basket and screen are still current.
     * A rejected human trade stays open for the warning and response window instead of closing from a click.
     */
    private suspend fun finishHumanTrade(original: OfferTradeInterface, feedback: BotTradeFeedback,
                                         sameBasket: () -> Boolean, blocker: () -> TradeBlocker?,
                                         project: (PlayerData) -> Unit,
                                         settle: () -> Unit): Boolean {
        var settled = false
        original.guardNativeTrade(validate = {
            bot.scriptStack.current() === this && sameBasket() && blocker() == null
        }, settle = {
            settled = true
            settle()
        }, keepOpenOnRejection = true, project = project)
        val otherRevision = original.otherOffer.revision
        fun offerOpen() = bot.overlays[OfferTradeInterface::class] === original
        val offerTimer = Stopwatch.createStarted()
        while (offerOpen() && sameBasket()) {
            val problem = blocker()
            if (problem != null) {
                feedback.awaitResponse(original, "${problem.reason} ${problem.adjustment}") {
                    !sameBasket() || blocker() == null
                }
                return false
            }
            if (!original.accepted) original.accept(bot)
            if (!offerOpen()) break
            feedback.send("My offer is ready. Please review it and accept.", otherRevision)
            if (offerTimer.elapsed().seconds >= 30) {
                feedback.awaitResponse(original, "I'm still waiting for you to accept the offer. Please click Accept.") {
                    !sameBasket() || blocker() != null
                }
                if (!offerOpen() || !sameBasket()) break
            } else waitFor(2.seconds) { !offerOpen() || !sameBasket() }
        }
        val confirm = bot.overlays[ConfirmTradeInterface::class]?.takeIf { it.offer === original } ?: return false
        val confirmTimer = Stopwatch.createStarted()
        fun confirmOpen() = bot.overlays[ConfirmTradeInterface::class] === confirm
        while (confirmOpen()) {
            val problem = blocker()
            if (problem != null) {
                feedback.awaitResponse(original, "${problem.reason} You can decline to return your items.") {
                    blocker() == null
                }
                continue
            }
            if (!confirm.accepted) confirm.accept(bot)
            if (!confirmOpen()) break
            if (confirmTimer.elapsed().seconds >= 30) {
                feedback.awaitResponse(original, "I'm still waiting for you to confirm. Please review and click Accept.") {
                    blocker() != null
                }
            } else waitFor(2.seconds) { !confirmOpen() }
        }
        return settled && confirm.completed
    }

    /**
     * Debits and learns from the real native transfer before window cleanup can cancel a waiting coroutine.
     */
    private fun settleNativeTrade(own: Map<Int, Int>, receiving: Map<Int, Int>, autonomous: Boolean = true) {
        remainingPurchaseCoins = remainingPurchaseCoins?.minus(own[COINS] ?: 0)
        fundedSale?.let { sale ->
            val amount = quantities(own.toItems(), true).getValue(sale.guard.itemId)
            sale.settle(bot, amount, receiving.getValue(COINS).toLong())
        }
        if (ordinaryVisit) {
            val useful = own.any { it.value > 0 } && receiving.any { it.value > 0 } &&
                (if (buying) receiving else own).any { it.key != COINS && it.value > 0 }
            visitBudget.settled(System.currentTimeMillis(), useful)
        }
        val planned = if (autonomous) quantities(receiving.toItems(), true).keys.firstOrNull {
            it in productionQuotedIds
        } else null
        if (planned != null) BotTradeIntentions.recordProductionPurchase(bot, planned, (own[COINS] ?: 0).toLong(),
            productionQuoteOwners[planned])
        BotOwnPrices.remember(bot, quantities(own.toItems(), true), quantities(receiving.toItems(), true))
        quantities(own.toItems(), true).keys.filter { it != COINS }.forEach {
            BotMarketExperience.completed(bot, it, buying = false)
        }
        quantities(receiving.toItems(), true).keys.filter { it != COINS }.forEach {
            BotMarketExperience.completed(bot, it, buying = true)
        }
        marketExperience.clear()
    }

    /**
     * Rechecks a finite goal's live target, maximum unit value and shared cash allowance on both trade screens.
     */
    private fun purchaseAllowed(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        if (!buying) return true
        val items = quantities(receiving.toItems(), true)
        remainingPurchaseCoins?.let { coins ->
            val target = purchaseTarget ?: return false
            val quantity = items[target.id] ?: return false
            if (items.size != 1 || own.keys != setOf(COINS) || own.getValue(COINS) > coins ||
                bot.totalItemAmount(target.id).toLong() + quantity > target.amount) return false
        }
        if (items.any { (id, amount) -> !BotTradeBuyingPolicy.allowsEquipmentPurchase(bot, id, amount) }) return false
        val groups = items.keys.mapNotNull(::purchaseGroup)
        return groups.size == groups.toSet().size && BotCashBudget.allowsTrade(bot, items, (own[COINS] ?: 0).toLong())
    }

    private fun supplyTradeAllowed(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        if (!purchaseAllowed(own, receiving)) return false
        val normalized = quantities(receiving.toItems(), true)
        if (fundedRune != null && (normalized.keys != setOf(PURE_ESSENCE) ||
                BotTradeIntentions.fundedRunePlan(bot) !== fundedRune ||
                !BotProductionPlanner.runeInputPurchaseAllowed(bot, fundedRune))) return false
        if (!BotPotionDemand.allows(bot, normalized) || !potionTradeAllowed(own, normalized) ||
            !BotFoodDemand.allows(bot, normalized) || !foodTradeAllowed(own, normalized) ||
            !utilityTradeAllowed(own, normalized)) return false
        val limits = normalized.keys.mapNotNull { id ->
            BotTradeIntentions.productionLimit(bot, id)?.let { id to it }
        }.toMap()
        val ids = normalized.keys.filter { it in productionQuotedIds || it in limits }
        if (ids.isEmpty()) return true
        if (own.any { it.key != COINS && it.value > 0 }) return false
        val coins = (own[COINS] ?: 0).toLong()
        var maximum = 0L
        var allowance = Long.MAX_VALUE
        for (id in ids) {
            val limit = limits[id]
            if (limit == null || productionQuoteExpiries[id]?.let { it != limit.expires } == true ||
                productionQuoteOwners[id]?.let { it !== limit.identity } == true) return false
            productionQuotedIds += id
            productionQuoteExpiries[id] = limit.expires
            productionQuoteOwners[id] = limit.identity
            val amount = normalized.getValue(id)
            if (amount.toLong() + bot.totalItemAmount(id) > limit.target || limit.maximumUnitPrice < 1L)
                return false
            val value = if (limit.maximumUnitPrice > Long.MAX_VALUE / amount) Long.MAX_VALUE
                else limit.maximumUnitPrice * amount
            maximum = if (value > Long.MAX_VALUE - maximum) Long.MAX_VALUE else maximum + value
            allowance = minOf(allowance, limit.maximumCoins)
        }
        return coins <= maximum && coins <= allowance
    }

    /**
     * Rechecks the shared piece reserve, captured prices and actual offered cash on both native trade screens.
     */
    private fun foodTradeAllowed(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        val foods = receiving.filterKeys { it in Food.ID_TO_FOOD &&
            !BotTradeIntentions.hasLiteralSupplyDemand(bot, it) }
        if (foods.isEmpty()) return true
        if (!BotFoodDemand.active(bot)) return foods.keys.none { it in foodQuoteIdentities } &&
            purpose == BotTradePurpose.MERCHANT_BUY
        val offeredCoins = (own[COINS] ?: 0).toLong()
        var maximum = 0L
        for ((id, amount) in foods) {
            if (foodQuoteIdentities[id]?.let { it != BotFoodDemand.identity(bot) } == true) return false
            val price = capturedPurchasePrice(id)
            val allowed = BotFoodDemand.constrain(BotTradeItem(Item(id, amount), price, purpose, bot), offeredCoins)
                ?: return false
            if (allowed.item.amount != amount) return false
            maximum += price * amount
        }
        return maximum <= BotFoodDemand.allowance(bot, offeredCoins) &&
            (foods.size != receiving.size || own.any { it.key != COINS && it.value > 0 } || offeredCoins <= maximum)
    }

    /**
     * Rechecks concrete utility ownership and captured buying prices before either trade screen is accepted.
     * A newly available shop invalidates an older expensive quote instead of changing the agreed basket.
     */
    private fun potionTradeAllowed(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        val potions = receiving.filterKeys { id ->
            game.player.item.consume.potion.PotionFamily.forId(id)?.let {
                BotPotionDemand.reserveDoses(bot, it) > 0
            } == true && !BotTradeIntentions.hasExactSupplyDemand(bot, id)
        }
        var maximum = 0L
        for ((id, amount) in potions) {
            val captured = capturedPurchasePrice(id)
            val allowed = BotPotionDemand.constrain(BotTradeItem(Item(id, amount), captured, purpose, bot))
                ?: return false
            if (allowed.item.amount != amount) return false
            maximum += captured * amount
        }
        return potions.isEmpty() || receiving.size != potions.size || own.any { it.key != COINS && it.value > 0 } ||
            (own[COINS] ?: 0).toLong() <= maximum
    }

    private fun capturedPurchasePrice(id: Int): Long = when {
        purchaseTarget?.id == id -> purchasePrice
        id in merchantQuotes -> merchantQuotes.getValue(id).price
        id in wantedBarterPrices -> wantedBarterPrices.getValue(id)
        else -> expected.firstOrNull { it.item.id == id }?.price
            ?: BotMarketExperience.buy(bot, id, tradePrice.applyBuy(BotMerchantValuation.peekGuide(id)))
    }

    private fun utilityTradeAllowed(own: Map<Int, Int>, receiving: Map<Int, Int>): Boolean {
        val utilities = receiving.filterKeys(BotReusableItems::isReusable)
        if (utilities.isEmpty()) return true
        var maximum = 0L
        for ((id, amount) in utilities) {
            if (amount < 1 || amount > BotUtilityPurchases.deficit(bot, id)) return false
            val captured = capturedPurchasePrice(id)
            val ceiling = BotUtilityPurchases.price(bot, id, captured,
                refundableCoins = (own[COINS] ?: 0).toLong())
            if (captured > ceiling) return false
            val value = if (ceiling > Long.MAX_VALUE / amount) Long.MAX_VALUE else ceiling * amount
            maximum = if (value > Long.MAX_VALUE - maximum) Long.MAX_VALUE else maximum + value
        }
        return receiving.size != utilities.size || own.any { it.key != COINS && it.value > 0 } ||
            (own[COINS] ?: 0).toLong() <= maximum
    }

    /**
     * Rejects unavailable and same-purpose partners before calculating any trade quantities or prices.
     */
    private fun eligibleTradePartner(other: Player): Boolean {
        if (other === bot || other.state != EntityState.ACTIVE || checkBlacklisted(other.username) ||
            BotSocialInteractions.engaged(bot) || BotConversations.engaged(bot) ||
            other.isRealBot() && (BotSocialInteractions.engaged(other) || BotConversations.engaged(other))) return false
        val existing = other.overlays[OfferTradeInterface::class]
        if (other.overlays.hasWindow() && existing?.other !== bot) return false
        if (!other.isRealBot()) return canStartOrdinaryHumanTrade(other) ||
                PlayerTradeAdvertisementMarket.live.directPurchase(this, other) != null
        val script = other.scriptStack.current() as? TradeBotScript ?: return false
        if (script.negotiating && other.tradingWith != bot.index && existing?.other !== bot) return false
        if (other.tradingWith != -1 && other.tradingWith != bot.index && existing?.other !== bot) return false
        return prepared && script.prepared && !forceBanking && !script.forceBanking && buying != script.buying
    }

    /**
     * Matches complementary purposes using fresh quantities and the existing exchange calculation.
     */
    private fun canTradeWith(other: Player): Boolean {
        if (!eligibleTradePartner(other)) return false
        if (!other.isRealBot()) return true
        return botExchange(other.scriptStack.current() as TradeBotScript) != null
    }

    /**
     * Gives one side of each supply visit the approach so its partner stays at the advertised trading spot.
     */
    private fun canInitiateWith(other: TradeBotScript): Boolean {
        if (buying && isGuardedMarketPair(other)) return false
        val seller = if (buying) other else this
        val buyer = if (buying) this else other
        return !seller.suppliesOnly || buying == (buyer.purchaseTarget != null)
    }

    private fun isGuardedMarketPair(other: TradeBotScript): Boolean = marketplace == other.marketplace &&
        (fundedSale?.waitForBuyer == true || other.fundedSale?.waitForBuyer == true)

    /**
     * Accepts only requests still addressed to this bot, including a reciprocal request that just opened a trade.
     */
    private fun canAcceptRequest(other: Player): Boolean =
        (other.tradingWith == bot.index || other.overlays[OfferTradeInterface::class]?.other === bot) &&
            canTradeWith(other)

    /**
     * Lets a waiting bot request yield to a live player request without consuming that player's place in the queue.
     */
    private fun hasHumanRequest(): Boolean = bot.tradeRequests.hasRequest { !it.isRealBot() && canAcceptRequest(it) }

    /** Exposes the selected scrutiny policy for future personality-specific negotiation behavior. */
    fun resolveScrutiny(other: Player): BotTradeScrutiny = BotTradeScrutiny.resolveScrutinyFor(bot, other)

    override fun onPaused() {
        completedExposure = null
        marketExperience.clear()
        partnerSearch = null
        cancelAdvertisementTrade()
        prepared = false
        marketplace.releaseTradingSpot(this)
        browsing = false
        browsingMarket = null
        BotSocialInteractions.cancel(bot)
        BotConversations.cancel(bot)
    }

    override suspend fun onBankRequested(initial: Boolean): Boolean {
        if (reactivePlayer != null) return false
        if (ordinaryVisit && visitBudget.expired(System.currentTimeMillis())) {
            endSession("Marketplace visit expired before another banking trip.")
            return false
        }
        if (purchaseExpired()) {
            endSession("Specific purchase deadline expired.")
            return false
        }
        marketExperience.clear()
        partnerSearch = null
        if (!initial) {
            marketplace.releaseTradingSpot(this)
            browsingMarket = null
        }
        BotSocialInteractions.cancel(bot)
        prepared = false
        BotConversations.cancel(bot)
        return true
    }

    /** Selects one pricing strategy when intentions are refreshed, rather than repricing during negotiation. */
    fun resolveTradePrice(): BotTradePrice = BotTradePrice.computePriceStrategy(bot)

    /** Records the expiry of a participant's temporary exclusion. */
    private fun addBlacklisted(name: String, duration: Duration) {
        blacklist[name] = Instant.now().plus(duration.toJavaDuration())
    }

    /** Tests exclusions without allowing expired entries to block a participant. */
    private fun checkBlacklisted(name: String): Boolean = blacklist[name]?.isAfter(Instant.now()) == true

    /** Finishes through the normal zoned-script lifecycle so shop fallback remains available. */
    private fun endSession(reason: String) {
        completedExposure = completedExposure ?: completedMarketExposure()
        marketExperience.clear()
        partnerSearch = null
        prepared = false
        marketplace.releaseTradingSpot(this)
        browsingMarket = null
        duration = Duration.ZERO
        bot.log(reason)
    }

    /** Returns the base id used to match bank notes and their unnoted counterparts. */
    private fun unnotedId(id: Int): Int = itemDef(id).unnotedId.orElse(id)

    /** Combines duplicate quantities, optionally normalizing notes, without overflowing item amounts. */
    private fun quantities(items: Collection<Item>, normalize: Boolean = false): Map<Int, Int> {
        val result = linkedMapOf<Int, Int>()
        for (item in items) {
            if (item.amount < 1) continue
            val id = if (normalize) unnotedId(item.id) else item.id
            result[id] = minOf(Int.MAX_VALUE.toLong(), (result[id] ?: 0).toLong() + item.amount).toInt()
        }
        return result
    }

    /** Converts prepared quotes into positive unit prices keyed by base item id. */
    private fun prices(items: List<BotTradeItem>): Map<Int, Long> =
        items.associate { unnotedId(it.item.id) to it.price.coerceAtLeast(1) }

    /** Converts a quantity basket into interface item requests. */
    private fun Map<Int, Int>.toItems(): List<Item> = map { (id, amount) -> Item(id, amount) }
}
