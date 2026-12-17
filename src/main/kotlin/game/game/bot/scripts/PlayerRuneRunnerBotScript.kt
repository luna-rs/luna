package game.bot.scripts

import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotTradeRequestStage
import api.bot.action.trading.RuneRunningTrade
import api.bot.script.BotScript
import api.bot.social.BotDirectedNotices
import api.predef.ext.*
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.canStartTrade
import engine.trade.tradingWith
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import org.apache.logging.log4j.LogManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a single, session-local paid arrangement with one real player.
 *
 * @author lare96
 */
internal class PlayerRuneRunnerBotScript(bot: Bot, val player: Player, route: Route,
                                         private var playerSuppliesEssence: Boolean) : BotScript(bot) {
    private companion object {
        val logger = LogManager.getLogger(PlayerRuneRunnerBotScript::class.java)
        val GREETINGS = listOf("Yo", "Hey", "Sup", "Hi", "Howdy", "Yoooo", "Lol", "Hiii", "Heyyy")
        const val OFFER_SECONDS = 60
        const val FIRST_TRADE_RESPONSE_SECONDS = 60
        const val ADD_AND_REPLY = "Add me, then PM yes or no. I'll wait $OFFER_SECONDS seconds."
        const val REPLY_PROMPT = "PM yes or no. I'll wait $OFFER_SECONDS seconds."
        const val WAIT_WARNING = "If you don't interact with me, I'll assume you don't need my services anymore."
    }

    private enum class EndReason(val message: String, val penalize: Boolean = false) {
        OFFER_EXPIRED("My offer expired before we agreed to a run.", penalize = true),
        OFFER_DECLINED("Got it. I've closed the offer.", penalize = true),
        QUOTE_UNAVAILABLE("I couldn't send you the quote, so I've closed the offer.", penalize = true),
        NO_ESSENCE("I've ended the running trip because I have no more essence."),
        SUPPLIES_FAILED("I've ended the running trip because I couldn't get my supplies ready."),
        ROUTE_FAILED("I've ended the running trip because I couldn't reach the altar."),
        RELOAD_FAILED("I've ended the running trip because I couldn't prepare another load."),
        FIRST_TRADE_TIMEOUT("I've ended the running trip because we didn't trade in time."),
        FIRST_TRADE_DECLINED("I've ended the running trip because you declined our first trade."),
        FIRST_TRADE_INTERRUPTED("I've ended the running trip because we couldn't finish our first trade."),
        FIRST_MEETING_LEFT("I've ended the running trip because you left before our first trade."),
        REPEAT_TRADE_TIMEOUT("I've ended the running trip because you took too long to trade me back."),
        FRIEND_REMOVED("I've ended the running trip because you removed me from your friends list."),
        PLAYER_OUT_OF_ESSENCE("I've ended the running trip because you're out of essence."),
        TRADE_OFF("I've ended the running trip because your trade requests were turned off."),
        RUNNER_IN_COMBAT("I've ended the running trip because I got into combat."),
        PLAYER_DIED("I've ended the running trip because you died."),
        RUNNER_DIED("I've ended the running trip because I died."),
        PLAYER_OFFLINE("The running trip ended because you logged out."),
        CONTACT_LOST("The running trip ended because we could no longer contact each other."),
        INTERRUPTED("I've ended the running trip because I had to leave.")
    }

    private val altar = route.altar
    private val altarName = altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }
    private var supplies = suppliesFor(route)
    private val accessItem = supplies.ownedAccessItem()
    private val inside = accessItem != null
    private val fee = bot.personality.let { PlayerRuneRunningTerms.quote(altar, it.kindness, it.intelligence, inside) }
    private var noteCredit = 0
    private var waitingForReply = false
    private var addedAsFriend = false
    private var answer: Boolean? = null
    private var arrived = false
    private var metBeforeFirstTrade = false
    private var completedFirstTrade = false
    private var returningWithLoad = false
    private var repeatWait: PlayerRuneRunWait? = null
    private var endReason: EndReason? = null
    private var trading = false
    private var routeRetryNotified = false

    private fun suppliesFor(route: Route) = RuneRunningSupplies(bot, altar, route.essenceId, tripTimeout = 10.minutes,
        walkAttempts = 3, onRouteRetry = ::notifyRouteRetry)

    override val actionSafety = ActionSafety.NONE
    override val allowsCombatResponse = false

    override fun allowsLoot(item: GroundItem): Boolean = false

    override suspend fun init(resumed: Boolean): Boolean {
        if (resumed) return end(EndReason.INTERRUPTED)
        if (shouldEnd() || !readyAfterReplyDelay()) return true
        if (playerSuppliesEssence) setNoteCredit()
        addedAsFriend = isFriend()
        if (!canQuote()) {
            if (player.privacyOptions.privateChat == PrivacyMode.OFF) {
                white("Set Private chat to Friends or On so I can send you the quote.")
            } else {
                white("Add me to get the quote. I'll wait $OFFER_SECONDS seconds.")
            }
            if (!waitFor(OFFER_SECONDS.seconds) { shouldEnd() || canQuote() }) return end(EndReason.QUOTE_UNAVAILABLE)
            if (shouldEnd() || !readyAfterReplyDelay()) return true
            if (!canQuote()) return end(EndReason.QUOTE_UNAVAILABLE)
            addedAsFriend = isFriend()
        }
        if (!sendQuote()) return shouldEnd() || end(EndReason.QUOTE_UNAVAILABLE)
        waitingForReply = true
        sendTerms()
        white(if (addedAsFriend) REPLY_PROMPT else ADD_AND_REPLY)
        if (!addedAsFriend) {
            if (!waitFor(OFFER_SECONDS.seconds) { shouldEnd() || isFriend() }) return end(EndReason.OFFER_EXPIRED)
            if (shouldEnd()) return true
            addedAsFriend = isFriend()
        }
        waitFor(OFFER_SECONDS.seconds) { shouldEnd() || answer != null }
        waitingForReply = false
        if (shouldEnd()) return true
        if (answer != true) return end(EndReason.OFFER_EXPIRED)
        if (!readyAfterReplyDelay()) return true

        if (!playerSuppliesEssence) {
            val stockedRoute = PlayerRuneRunning.stockedRoute(bot, altar, minimum = BATCH) ?: return end(EndReason.NO_ESSENCE)
            if (stockedRoute.essenceId != supplies.essenceId) supplies = suppliesFor(stockedRoute)
        }

        white("I've accepted your deal. I'm preparing to head to the altar now.")
        val meetingSpot = if (inside) "inside" else "outside"
        white("Meet me $meetingSpot the $altarName altar.")
        if (supplies.prepare(accessItem, loadEssence = !playerSuppliesEssence) { !shouldEnd() }) return false
        return shouldEnd() || end(EndReason.SUPPLIES_FAILED)
    }

    override suspend fun run(): Boolean {
        if (shouldEnd()) return true
        val returning = returningWithLoad
        if (!arrived || returning || !atMeetingSpot(bot.position)) {
            if (!supplies.walkToAltar(inside)) return shouldEnd() || end(EndReason.ROUTE_FAILED)
            if (shouldEnd()) return true
        }
        returningWithLoad = false
        val paid = if (completedFirstTrade) repeatTrade(returning) else firstTrade()
        if (!paid || shouldEnd()) return true

        if (playerSuppliesEssence) {
            white("I've received payment and swapped your notes for loose essence. Trade me when you're ready for another load.")
            return false
        }
        if (!supplies.hasNotesForLoad()) {
            playerSuppliesEssence = true
            setNoteCredit()
            white("I'm out of my own essence. I can keep running if you supply the notes.")
            sendTerms()
            return false
        }
        val reloadMessage = if (altar == Altar.NATURE) {
            "I've received payment. I'm heading to the general store to unnote the next load."
        } else {
            "I've received payment. I'm heading to the bank to do another run."
        }
        white(reloadMessage)
        if (!supplies.nextLoad()) return shouldEnd() || end(EndReason.RELOAD_FAILED)
        returningWithLoad = true
        return false
    }

    private suspend fun firstTrade(): Boolean {
        arrived = true
        white("I'm at the altar, please trade me in 600 seconds or I'll leave.")
        trading = true
        try {
            if (!waitFor(10.minutes) { shouldEnd() || readyToTrade(acceptPlayerRequestOnly = false) }) {
                end(EndReason.FIRST_TRADE_TIMEOUT)
                return false
            }
            if (shouldEnd()) return false
            return tradeLoad().also { paid ->
                if (!paid && !shouldEnd()) end(EndReason.FIRST_TRADE_INTERRUPTED)
            }
        } finally {
            trading = false
            closeTrade()
        }
    }

    private suspend fun repeatTrade(returning: Boolean): Boolean {
        val window = PlayerRuneRunWait()
        repeatWait = window
        if (returning) white("I'm back with another load. Please trade me within 600 seconds.")
        trading = true
        try {
            while (!shouldEnd()) {
                if (readyToTrade(acceptPlayerRequestOnly = true) && tradeLoad(window)) return true
                delay(1.seconds)
            }
            return false
        } finally {
            trading = false
            closeTrade()
        }
    }

    private suspend fun tradeLoad(window: PlayerRuneRunWait? = null): Boolean {
        fun open() = bot.overlays[OfferTradeInterface::class]?.other === player
        fun canTrade() = !shouldEnd() && canTradeHere()
        var settled = false
        try {
            val requestWindow = window?.remaining() ?: FIRST_TRADE_RESPONSE_SECONDS.seconds
            val stage = BotTradeRequestStage(bot, player).sendAndAwaitPlayer(requestWindow) {
                canTrade() && (window == null || open() || player.tradingWith == bot.index)
            }
            if (stage == null) {
                if (window == null && !shouldEnd()) end(EndReason.FIRST_TRADE_TIMEOUT)
                return false
            }
            RuneRunningTrade.deliver(bot, player, stage, Item(supplies.essenceId, BATCH), Item(COINS, fee),
                noteCredit.takeIf { playerSuppliesEssence }, window?.remaining(),
                onPaid = {
                    settled = true
                    completedFirstTrade = true
                    repeatWait = null
                }, canContinue = ::canTrade)
            return settled
        } finally {
            closeTrade()
        }
    }

    fun playerDeclinedTrade() {
        if (!completedFirstTrade) {
            end(EndReason.FIRST_TRADE_DECLINED)
        } else if (!shouldEnd() && repeatWait?.enterStandby() == true) {
            white("Trade me again when you're ready.")
        }
    }

    private fun setNoteCredit() {
        noteCredit = PlayerRuneRunningTerms.supplyUnitCredit(fee, bot.world.economy.getPrice(supplies.essenceId))
    }

    private fun readyToTrade(acceptPlayerRequestOnly: Boolean): Boolean =
        canTradeHere() && (bot.overlays[OfferTradeInterface::class]?.other === player ||
            (player.tradingWith == bot.index || !acceptPlayerRequestOnly) &&
            bot.canStartTrade() && player.canStartTrade() && standApart(::atMeetingSpot))

    private fun notifyRouteRetry() {
        if (!routeRetryNotified && !shouldEnd()) {
            routeRetryNotified = white("I'm held up on the way. I'll try again.")
        }
    }

    private suspend fun readyAfterReplyDelay(): Boolean {
        delay(2.seconds, 4.seconds)
        return !shouldEnd()
    }

    private fun sendQuote(): Boolean {
        val greeting = GREETINGS.random()
        val quote = if (playerSuppliesEssence) "$greeting, I can run $altarName for you, but you'll need to supply essence."
            else "$greeting, $altarName altar runs for $fee gp each."
        return BotDirectedNotices.privateMessage(bot, player, quote)
    }

    private fun sendTerms() {
        if (playerSuppliesEssence) {
            val gp = "${RuneRunningTrade.feeAfterEssence(fee, noteCredit, BATCH.toLong())} gp"
            white("I need at least $BATCH noted essence and $gp per run.", listOf("$BATCH noted essence", gp))
        } else {
            val gp = "$fee GP"
            white("I'll need $gp per trade.", listOf(gp))
        }
    }

    private fun white(message: String, red: List<String> = emptyList()): Boolean =
        BotDirectedNotices.white(bot, player, message, red)

    private fun isFriend(): Boolean = bot.usernameHash in player.friends

    private fun canQuote(): Boolean = when (player.privacyOptions.privateChat) {
        PrivacyMode.ON -> true
        PrivacyMode.FRIENDS -> isFriend()
        else -> false
    }

    private fun playerAtAltar(): Boolean = PlayerRuneRunningTerms.atAltar(altar, player.position)

    private fun canTradeHere(): Boolean = atMeetingSpot(player.position)

    private fun atMeetingSpot(position: Position): Boolean =
        if (inside) PlayerRuneRunningTerms.inside(altar, position) else PlayerRuneRunningTerms.outside(altar, position)

    private fun standApart(canStandAt: (Position) -> Boolean): Boolean {
        val tile = bot.position
        if (tile != player.position) return true
        if (bot.walking.isEmpty && !bot.navigator.isActive) {
            Direction.NESW.any { direction ->
                val next = tile.translate(1, direction)
                canStandAt(next) && bot.navigator.step(direction, false)
            }
        }
        return false
    }

    fun tick(): Boolean {
        if (shouldEnd()) return true
        if (repeatWait?.takeWarning() == true) white(WAIT_WARNING)
        return false
    }

    private fun shouldEnd(): Boolean {
        if (endReason != null) return true
        if (!player.isAlive) return end(EndReason.PLAYER_DIED)
        if (!bot.isAlive) return end(EndReason.RUNNER_DIED)
        if (!BotDirectedNotices.canContact(bot, player)) {
            val reason = when {
                player.state != EntityState.ACTIVE || player.world.getPlayer(player.usernameHash).orElse(null) !== player ->
                    EndReason.PLAYER_OFFLINE
                bot.state != EntityState.ACTIVE || bot.world.getPlayer(bot.usernameHash).orElse(null) !== bot ->
                    EndReason.INTERRUPTED
                else -> EndReason.CONTACT_LOST
            }
            return end(reason)
        }
        if (addedAsFriend && !isFriend()) return end(EndReason.FRIEND_REMOVED)
        if (!BotDirectedNotices.acceptsTradingRequests(player)) return end(EndReason.TRADE_OFF)
        if (bot.combat.inCombat()) return end(EndReason.RUNNER_IN_COMBAT)
        if (answer == false) return end(EndReason.OFFER_DECLINED)
        if (arrived && !completedFirstTrade) {
            if (playerAtAltar()) metBeforeFirstTrade = true
            else if (metBeforeFirstTrade) return end(EndReason.FIRST_MEETING_LEFT)
        }
        if (repeatWait?.remaining() == Duration.ZERO) return end(EndReason.REPEAT_TRADE_TIMEOUT)
        return false
    }

    private fun end(reason: EndReason): Boolean {
        if (endReason != null) return true
        endReason = reason
        if (reason.penalize) PlayerRuneRunning.penalize(this)
        if (!white(reason.message)) {
            logger.info("Player-hired rune run ended without notice, runner={} player={} reason={}",
                bot.username, player.username, reason)
        }
        return true
    }

    fun reply(text: String) {
        if (PlayerRuneRunningTerms.isOutOfEssence(text) && endFromChat(atAltarOnly = false)) return
        if (waitingForReply && answer == null && !shouldEnd()) answer = PlayerRuneRunningTerms.answer(text)
    }

    fun endFromChat(atAltarOnly: Boolean): Boolean {
        if (answer != true || shouldEnd() || (atAltarOnly && !playerAtAltar())) return false
        return end(EndReason.PLAYER_OUT_OF_ESSENCE)
    }

    fun allowsTradeWith(other: Player): Boolean = trading && player === other && !shouldEnd() && canTradeHere()

    private fun closeTrade() {
        if (bot.overlays[OfferTradeInterface::class]?.other === player ||
            bot.overlays[ConfirmTradeInterface::class]?.offer?.other === player) bot.overlays.closeWindows()
        if (bot.tradingWith == player.index) bot.tradingWith = -1
        if (player.tradingWith == bot.index) player.tradingWith = -1
    }

    override fun paused() {
        bot.navigator.cancel()
        bot.walking.clear()
    }

    override suspend fun finish() {
        if (!shouldEnd()) end(EndReason.INTERRUPTED)
        PlayerRuneRunning.release(this)
        closeTrade()
        bot.navigator.cancel()
        bot.walking.clear()
    }

    override fun snapshot() = null
}

/**
 * Tracks the shared deadline while waiting for another settled trade.
 *
 * @author lare96
 */
internal class PlayerRuneRunWait(private val clock: () -> Long = System::nanoTime) {
    private val started = clock()
    private var lastWarning = 10.minutes
    private var standbyNotified = false

    fun remaining(): Duration = (10.minutes - (clock() - started).nanoseconds).coerceAtLeast(Duration.ZERO)

    fun takeWarning(): Boolean {
        val remaining = remaining()
        if (remaining == Duration.ZERO || remaining > 5.minutes) return false
        val milestone = if (remaining <= 2.minutes) 2.minutes else 5.minutes
        if (milestone >= lastWarning) return false
        lastWarning = milestone
        return true
    }

    fun enterStandby(): Boolean {
        if (standbyNotified) return false
        standbyNotified = true
        return true
    }
}
