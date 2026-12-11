package api.bot.action.trading

import api.bot.Suspendable.waitFor
import api.bot.script.BotScript.ActionSafety
import api.predef.ext.*
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.tradingWith
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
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
                                 fee: Item, canContinue: () -> Boolean): Boolean =
        ExactBotTrade.exchange(bot, player, listOf(essence), listOf(fee), canContinue = canContinue, deliveryStage = stage)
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
                         onPaid: () -> Unit = {}, deliveryStage: BotTradeOfferStage? = null,
                         canContinue: () -> Boolean): Boolean {
        if (bot === other || (give.isEmpty() && receive.isEmpty())) return false
        val outgoing = quantities(give) ?: return false
        if (quantities(receive) == null || outgoing.any { (id, amount) ->
                bot.inventory.computeAmountForId(id).toLong() < amount
            }) return false

        fun ready() = bot.state == EntityState.ACTIVE && other.state == EntityState.ACTIVE &&
            ActionSafety.NON_COMBAT.allows(bot) &&
            (if (other is Bot) ActionSafety.NON_COMBAT.allows(other) else other.isAlive) && canContinue()
        val fee = deliveryStage?.let { receive.single() }
        val feedback = fee?.let { BotTradeFeedback(bot, other) }
        var offer: OfferTradeInterface? = null
        var success = false
        try {
            success = withTimeoutOrNull(if (fee != null) 4.minutes else 75.seconds) {
                if (!ready()) return@withTimeoutOrNull false
                val stage = deliveryStage ?: BotTradeRequestStage(bot, other).sendAndAwait(::ready)
                    ?: return@withTimeoutOrNull false
                val screen = bot.overlays[OfferTradeInterface::class]
                    ?: return@withTimeoutOrNull false
                if (screen.other !== other || screen.items.filterNotNull().isNotEmpty())
                    return@withTimeoutOrNull false
                offer = screen
                screen.samplesMarketPrices = false
                val partner = screen.otherOffer
                if (fee != null) {
                    feedback?.sendWhite("The agreed fee is ${fee.amount} gp for ${give.single().amount} essence.", partner.revision)
                }
                if (!stage.offerAll(give)) return@withTimeoutOrNull false
                fun paymentValid(): Boolean {
                    val offered = partner.items.filterNotNull()
                    return if (fee == null) matches(offered, receive)
                    else quantities(offered)?.let { it.size == 1 && (it[fee.id] ?: 0) >= fee.amount } == true
                }
                fun valid(): Boolean = ready() && partner.other === bot &&
                    matches(screen.items.filterNotNull(), give) && paymentValid() &&
                    bot.inventory.hasSpaceForAll(partner.items) && other.inventory.hasSpaceForAll(screen.items)
                fun offerOpen(): Boolean = bot.overlays[OfferTradeInterface::class] === screen
                fun explainOffer() {
                    if (fee == null || partner.items.size() == 0) return
                    val offered = partner.items.computeAmountForId(fee.id)
                    val message = when {
                        offered < fee.amount -> "I need at least ${fee.amount} gp. You've offered $offered gp."
                        !paymentValid() -> "Please offer only coins for this run."
                        !other.inventory.hasSpaceForAll(screen.items) -> "You need space for ${give.single().amount} essence."
                        else -> return
                    }
                    feedback?.sendWhite(message, partner.revision)
                }

                screen.guardNativeTrade(validate = ::valid, settle = onPaid, keepOpenOnRejection = fee != null)
                suspend fun awaitConfirmation(): BotTradeConfirmStage? {
                    do {
                        if (!waitFor(if (fee != null) 90.seconds else 20.seconds) {
                                if (!offerOpen() || !ready() || valid()) true
                                else {
                                    explainOffer()
                                    false
                                }
                            } || !offerOpen() || !valid()) return null
                        val revision = partner.revision
                        val confirmation = stage.offerAndAwait { partner.revision == revision && valid() }
                        if (confirmation != null) return confirmation
                    } while (fee != null && offerOpen() && ready())
                    return null
                }

                val confirmation = awaitConfirmation() ?: return@withTimeoutOrNull false
                if (bot.overlays[ConfirmTradeInterface::class]?.offer !== screen ||
                    other.overlays[ConfirmTradeInterface::class]?.offer !== partner || !valid())
                    return@withTimeoutOrNull false
                confirmation.confirmAndAwait()
            } == true
            return success
        } finally {
            if (!success && offer != null && (bot.overlays[OfferTradeInterface::class] === offer ||
                    bot.overlays[ConfirmTradeInterface::class]?.offer === offer)) BotTradeStage(bot, other).decline()
            if (bot.tradingWith == other.index) bot.tradingWith = -1
        }
    }
}
