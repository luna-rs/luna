package api.bot.action.trading

import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotTradeManager.CONFIRM_WAIT_SECONDS
import api.bot.action.trading.BotTradeManager.OFFER_WAIT_SECONDS
import api.bot.script.BotScript.ActionSafety
import api.predef.ext.*
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.TradeNoteExchange
import engine.trade.tradingWith
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Exchanges exact rune-running baskets through each participant's own native trade actions.
 *
 * @author lare96
 */
object RuneRunningTrade {
    internal fun matches(items: Collection<Item?>, expected: List<Item>): Boolean = ExactBotTrade.matches(items, expected)

    suspend fun exchange(bot: Bot, other: Bot, give: List<Item>, receive: List<Item>,
                         onPaid: () -> Unit = {}, canContinue: () -> Boolean): Boolean =
        give.isNotEmpty() && receive.isNotEmpty() && ExactBotTrade.exchange(bot, other, give, receive, onPaid, canContinue = canContinue)

    internal suspend fun deliver(bot: Bot, player: Player, stage: BotTradeOfferStage, essence: Item,
                                 fee: Item, notePrice: Int?, deliveryWindow: Duration?, onPaid: () -> Unit,
                                 canContinue: () -> Boolean): Boolean {
        val supplied = notePrice?.let { TradeNoteExchange(essence) }
        val give = if (supplied == null) listOf(essence) else emptyList()
        return ExactBotTrade.exchange(bot, player, give, listOf(fee), onPaid, offerStage = stage,
            minimumFee = fee, supplied = supplied, notePrice = notePrice ?: 0, deliveryWindow = deliveryWindow,
            canContinue = canContinue)
    }

    internal fun feeAfterEssence(fee: Int, notePrice: Int, notes: Long): Int =
        fee - (notePrice.toLong() * notes).coerceAtMost(fee - 1L).toInt()
}

/**
 * Uses both bots' own native trade screens to exchange prearranged items, including one-way quest handovers.
 *
 * @author lare96
 */
internal object ExactBotTrade {

    /**
     * Counts real item ids without merging notes with their unnoted counterparts or overflowing quantities.
     */
    private fun quantities(items: Collection<Item?>): Map<Int, Long>? {
        val result = mutableMapOf<Int, Long>()
        for (item in items.filterNotNull()) {
            if (item.amount <= 0 || item.isDynamic) return null
            val total = (result[item.id] ?: 0L) + item.amount.toLong()
            if (total > Int.MAX_VALUE) return null
            result[item.id] = total
        }
        return result
    }

    internal fun matches(items: Collection<Item?>, expected: List<Item>): Boolean {
        val actual = quantities(items) ?: return false
        val target = quantities(expected) ?: return false
        return actual == target
    }

    /**
     * Checks the current partnership, agreed delivery or exchange, and both inventory capacities at native settlement.
     * The two participating scripts send their own request, offer and acceptance actions.
     */
    suspend fun exchange(bot: Bot, other: Player, give: List<Item>, receive: List<Item>,
                         onPaid: () -> Unit = {}, offerStage: BotTradeOfferStage? = null, minimumFee: Item? = null,
                         supplied: TradeNoteExchange? = null, notePrice: Int = 0,
                         deliveryWindow: Duration? = null, canContinue: () -> Boolean): Boolean {
        if (bot === other || (give.isEmpty() && receive.isEmpty())) return false
        val outgoing = quantities(give) ?: return false
        if (quantities(receive) == null || outgoing.any { (id, amount) ->
                bot.inventory.computeAmountForId(id).toLong() < amount
            }) return false

        fun ready() = bot.state == EntityState.ACTIVE && other.state == EntityState.ACTIVE &&
            ActionSafety.NON_COMBAT.allows(bot) &&
            (if (other is Bot) ActionSafety.NON_COMBAT.allows(other) else other.isAlive) && canContinue()
        val feedback = offerStage?.let { BotTradeFeedback(bot, other) }
        var offer: OfferTradeInterface? = null
        var success = false
        try {
            success = withTimeoutOrNull(deliveryWindow ?: if (offerStage != null) 4.minutes else 75.seconds) {
                if (!ready()) return@withTimeoutOrNull false
                val stage = offerStage ?: BotTradeRequestStage(bot, other).sendAndAwait(::ready)
                    ?: return@withTimeoutOrNull false
                val screen = bot.overlays[OfferTradeInterface::class]
                    ?: return@withTimeoutOrNull false
                if (screen.other !== other || screen.items.filterNotNull().isNotEmpty())
                    return@withTimeoutOrNull false
                offer = screen
                screen.samplesMarketPrices = false
                val partner = screen.otherOffer
                fun paymentProblem(): String? {
                    val fee = minimumFee ?: return null
                    val offered = quantities(partner.items.filterNotNull()).orEmpty()
                    val notes = supplied?.let { offered[it.noteId] ?: 0L } ?: 0L
                    if (supplied != null && notes < supplied.essence.amount) {
                        return "Please offer at least ${supplied.essence.amount} noted ${supplied.essence.itemDef.name.lowercase()}. You've offered $notes."
                    }
                    val required = RuneRunningTrade.feeAfterEssence(fee.amount, notePrice, notes)
                    val coins = offered[fee.id] ?: 0L
                    if (coins < required) return "I need at least $required gp. You've offered $coins gp."
                    if (offered.keys.any { it != fee.id && it != supplied?.noteId }) {
                        return if (supplied == null) "Please offer only coins for this run."
                        else "Please offer only the requested noted essence and coins for this run."
                    }
                    return null
                }
                fun valid(): Boolean = ready() && partner.other === bot &&
                    matches(screen.items.filterNotNull(), give) &&
                    (if (minimumFee == null) matches(partner.items.filterNotNull(), receive) else paymentProblem() == null) &&
                    partner.fitsIn(bot, screen) && screen.fitsIn(other, partner)
                fun offerOpen(): Boolean = bot.overlays[OfferTradeInterface::class] === screen
                fun explainOffer() {
                    if (feedback == null || partner.items.size() == 0) return
                    val message = paymentProblem() ?: if (!screen.fitsIn(other, partner)) {
                        "You need space for ${supplied?.essence?.amount ?: give.single().amount} essence."
                    } else return
                    feedback.sendWhite(message, partner.revision)
                }

                screen.guardNativeTrade(validate = ::valid, settle = onPaid, keepOpenOnRejection = offerStage != null)
                if (supplied != null) {
                    if (!screen.offerNoteExchange(bot, supplied)) return@withTimeoutOrNull false
                } else if (!stage.offerAll(give)) return@withTimeoutOrNull false
                suspend fun awaitConfirmation(): BotTradeConfirmStage? {
                    do {
                        if (!waitFor(deliveryWindow ?: if (offerStage != null) 90.seconds else 20.seconds) {
                                if (!offerOpen() || !ready() || valid()) true
                                else {
                                    explainOffer()
                                    false
                                }
                            } || !offerOpen() || !valid()) return null
                        val revision = partner.revision
                        val confirmation = stage.offerAndAwait(deliveryWindow ?: OFFER_WAIT_SECONDS.seconds) {
                            partner.revision == revision && valid()
                        }
                        if (confirmation != null) return confirmation
                    } while (offerStage != null && offerOpen() && ready())
                    return null
                }

                val confirmation = awaitConfirmation() ?: return@withTimeoutOrNull false
                if (bot.overlays[ConfirmTradeInterface::class]?.offer !== screen ||
                    other.overlays[ConfirmTradeInterface::class]?.offer !== partner || !valid())
                    return@withTimeoutOrNull false
                confirmation.confirmAndAwait(deliveryWindow ?: CONFIRM_WAIT_SECONDS.seconds)
            } == true
            return success
        } finally {
            if (!success && offer != null && (bot.overlays[OfferTradeInterface::class] === offer ||
                    bot.overlays[ConfirmTradeInterface::class]?.offer === offer)) BotTradeStage(bot, other).decline()
            if (bot.tradingWith == other.index) bot.tradingWith = -1
        }
    }
}
