package game.bot.scripts

import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotTradeRequestStage
import api.bot.action.trading.RuneRunningTrade
import api.bot.script.BotScript
import api.bot.social.BotDirectedNotices
import api.bot.social.BotNoticeLines
import api.predef.itemDef
import api.predef.ext.*
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.player.chat.sendPrivateChat
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.canStartTrade
import engine.trade.tradingWith
import io.luna.game.model.Direction
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.net.codec.ByteMessage
import io.luna.util.StringUtils
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a single, session-local paid arrangement with one real player.
 *
 * @author lare96
 */
internal class PlayerRuneRunnerBotScript(bot: Bot, val player: Player, route: Route,
                                         private var playerSuppliesEssence: Boolean) : BotScript(bot) {
    private companion object {
        val GREETINGS = listOf("Yo", "Hey", "Sup", "Hi", "Howdy", "Yoooo", "Lol", "Hiii", "Heyyy")
        val ROUTE_RETRY_LINES = listOf(
            "Hang tight, small hiccup. I'm still on my way.",
            "Got held up for a bit. Still on my way.",
            "Hit a snag on the way. Giving it another go."
        )
        const val ADD_AND_REPLY = "Add me, then PM yes or no. I'll wait 30 seconds."
        const val REPLY_PROMPT = "PM yes or no. I'll wait 30 seconds."
        const val EXPIRED = "My offer expired. Ask at the marketplace again for another runner."
        const val REMOVED = "You removed me as a friend, so I'll assume you don't need my services anymore."
        const val TRADE_RESPONSE_SECONDS = 60
    }

    private val altar = route.altar
    private val altarName = altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }
    private var supplies = suppliesFor(route)
    private val accessItem = supplies.ownedAccessItem()
    private val inside = accessItem != null
    private val fee = bot.personality.let { PlayerRuneRunningTerms.quote(altar, it.kindness, it.intelligence, inside) }
    private val essenceName get() = itemDef(supplies.essenceId).name.lowercase()
    private val supplyRequest get() = "Bring at least $BATCH noted $essenceName per run."
    private var noteCredit = 0
    private var waitingForReply = false
    private var addedAsFriend = false
    private var answer: Boolean? = null
    private var arrived = false
    private var met = false
    private var playerEnded = false
    private var trading = false
    private var removalNotified = false
    private var routeRetryNotified = false

    private fun suppliesFor(route: Route) = RuneRunningSupplies(bot, altar, route.essenceId, tripTimeout = 10.minutes,
        walkAttempts = 3, onRouteRetry = ::notifyRouteRetry)

    override val actionSafety = ActionSafety.NONE
    override val allowsCombatResponse = false

    override fun allowsLoot(item: GroundItem): Boolean = false

    override suspend fun init(resumed: Boolean): Boolean {
        if (resumed || shouldEnd() || !readyAfterReplyDelay()) return true
        if (playerSuppliesEssence) setNoteCredit()
        addedAsFriend = isFriend()
        if (!canQuote()) {
            val message = if (addedAsFriend) "I can run essence for you at $altarName altar."
                else "Add me for $altarName altar runs."
            val privacy = if (player.privacyOptions.privateChat == PrivacyMode.OFF) {
                " Set Private chat to Friends or On."
            } else ""
            val supplyNotice = if (playerSuppliesEssence) " $supplyRequest I'll credit it against my fee." else ""
            if (!BotDirectedNotices.white(bot, player, "$message$supplyNotice$privacy I'll wait 30 seconds.")) return true
            if (!waitFor(30.seconds) { shouldEnd() || canQuote() }) {
                expireOffer()
                return true
            }
            if (shouldEnd() || !readyAfterReplyDelay() || !canQuote()) return true
            addedAsFriend = isFriend()
        }
        if (!sendQuote()) return true
        if (!addedAsFriend) {
            if (!waitFor(30.seconds) { shouldEnd() || isFriend() }) {
                expireOffer()
                return true
            }
            if (shouldEnd()) return true
            addedAsFriend = isFriend()
            if (!addedAsFriend) return true
        }
        waitFor(30.seconds) { shouldEnd() || answer != null }
        waitingForReply = false
        if (shouldEnd()) return true
        if (answer != true) {
            expireOffer()
            return true
        }
        if (!readyAfterReplyDelay()) return true
        if (!playerSuppliesEssence) {
            val stockedRoute = PlayerRuneRunning.stockedRoute(bot, altar)
            if (stockedRoute == null) {
                sendUpdate("I'm short on essence and can't take the job.")
                return true
            }
            if (stockedRoute.essenceId != supplies.essenceId) supplies = suppliesFor(stockedRoute)
        }

        if (!playerSuppliesEssence) {
            val meetingSpot = if (inside) "inside" else "outside"
            sendUpdate("Deal. Meet me $meetingSpot the $altarName altar.")
        }

        if (supplies.prepare(accessItem, loadEssence = !playerSuppliesEssence) { !shouldEnd() }) return false
        if (!shouldEnd()) sendUpdate("I couldn't get my supplies ready. The run is off.")
        return true
    }

    override suspend fun run(): Boolean {
        if (shouldEnd()) return true
        if (!supplies.walkToAltar(inside)) {
            if (!shouldEnd()) sendUpdate("I couldn't reach the $altarName altar. The run is off.")
            return true
        }
        if (shouldEnd()) return true
        if (!arrived) {
            arrived = true
            if (playerSuppliesEssence) {
                val meetingSpot = if (inside) "inside" else "outside"
                val altar = altarName.lowercase()
                sendUpdate(
                    "I'm $meetingSpot the $altar altar. Give me $BATCH noted essence and $suppliedPayment gp.",
                    "I'm $meetingSpot $altar altar. Bring $BATCH notes + $suppliedPayment gp."
                )
                sendUpdate("I'll give you $BATCH loose essence.")
            } else {
                sendUpdate("I'm here at the $altarName altar.")
            }
        }

        if (playerSuppliesEssence) {
            tradePlayerSuppliedLoads()
            return true
        }
        if (!tradeLoad() || shouldEnd()) return true
        if (supplies.nextLoad()) return false
        if (shouldEnd()) return true
        playerSuppliesEssence = true
        setNoteCredit()
        sendUpdate("$supplyRequest $suppliedTerms")
        return false
    }

    private suspend fun tradePlayerSuppliedLoads() {
        var firstLoad = true
        var waitForPlayerRequest = false
        while (!shouldEnd()) {
            val paid = tradeLoad { !waitForPlayerRequest && (firstLoad || hasSuppliesForNextTrade()) }
            if (!met || shouldEnd()) return
            firstLoad = false
            waitForPlayerRequest = !paid
        }
    }

    private suspend fun tradeLoad(shouldRequest: () -> Boolean = { true }): Boolean {
        trading = true
        try {
            if (!waitForTrade(shouldRequest)) return false
            val stage = BotTradeRequestStage(bot, player).sendAndAwaitPlayer(TRADE_RESPONSE_SECONDS, ::sendTradeTerms) {
                !shouldEnd() && canTradeHere()
            }
            val credit = noteCredit.takeIf { playerSuppliesEssence }
            val paid = stage != null && RuneRunningTrade.deliver(bot, player, stage,
                Item(supplies.essenceId, BATCH), Item(COINS, fee), credit) {
                    !shouldEnd() && canTradeHere()
                }
            if (!paid && !shouldEnd()) {
                sendUpdate(when {
                    playerSuppliesEssence -> "Trade me when you're ready for another load."
                    stage == null -> "The trade request closed. I'm heading off."
                    else -> "The delivery trade ended. I'm heading off."
                })
            }
            return paid
        } finally {
            trading = false
            closeTrade()
        }
    }

    private suspend fun waitForTrade(shouldRequest: () -> Boolean): Boolean {
        do {
            if (waitFor(10.minutes) { shouldEnd() || readyToTrade(shouldRequest) }) return !shouldEnd()
        } while (playerSuppliesEssence && met)
        if (!shouldEnd()) sendUpdate("We couldn't meet for the trade. I'm heading off.")
        return false
    }

    private fun hasSuppliesForNextTrade(): Boolean {
        val noteId = itemDef(supplies.essenceId).notedId.orElse(-1)
        val inventory = player.inventory
        return noteId >= 0 && inventory.computeAmountForId(noteId) >= BATCH &&
                inventory.capacity() - inventory.size() >= BATCH
    }

    private fun setNoteCredit() {
        noteCredit = PlayerRuneRunningTerms.supplyUnitCredit(fee, bot.world.economy.getPrice(supplies.essenceId))
    }

    private fun readyToTrade(shouldRequest: () -> Boolean): Boolean =
        canTradeHere() && (bot.overlays[OfferTradeInterface::class]?.other === player ||
            (player.tradingWith == bot.index || shouldRequest()) &&
            bot.canStartTrade() && player.canStartTrade() && standApart(::atMeetingSpot))

    private fun sendTradeTerms(awaitingReply: Boolean) {
        if (playerSuppliesEssence) return
        val terms = "$BATCH $essenceName for $fee gp."
        sendUpdate(if (awaitingReply) "$terms I'll wait $TRADE_RESPONSE_SECONDS seconds." else terms)
    }

    private fun notifyRouteRetry() {
        if (!routeRetryNotified && !shouldEnd()) {
            routeRetryNotified = privateMessage(ROUTE_RETRY_LINES.random())
        }
    }

    private fun sendUpdate(message: String, compactMessage: String? = null) {
        if (!privateMessage(message, compactMessage)) BotDirectedNotices.white(bot, player, message)
    }

    private suspend fun readyAfterReplyDelay(): Boolean {
        delay(2.seconds, 4.seconds)
        return !shouldEnd()
    }

    private fun sendQuote(): Boolean {
        val greeting = GREETINGS.random()
        val quote = if (playerSuppliesEssence) {
            "$greeting, I can run $altarName for you. $supplyRequest $suppliedTerms " +
                    "Say 'no more essence' when you're done."
        } else "$greeting, $altarName altar runs for $fee gp each."
        if (!privateMessage(quote)) return false
        waitingForReply = true
        BotDirectedNotices.white(bot, player, if (addedAsFriend) REPLY_PROMPT else ADD_AND_REPLY)
        return true
    }

    private val suppliedPayment: Int
        get() = RuneRunningTrade.feeAfterEssence(fee, noteCredit, BATCH.toLong())

    private val suppliedTerms: String
        get() = "With $BATCH notes it's $suppliedPayment gp. Extra notes take $noteCredit gp each off the fee, down to 1 gp. " +
            "I'll give you $BATCH loose essence and keep any extra notes."

    private fun expireOffer() {
        waitingForReply = false
        PlayerRuneRunning.penalize(this)
        BotDirectedNotices.white(bot, player, EXPIRED)
    }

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

    fun shouldEnd(): Boolean {
        if (playerEnded || !BotDirectedNotices.canContact(bot, player) || !BotDirectedNotices.acceptsTradingRequests(player) ||
            !player.isAlive || bot.combatLevel >= PlayerRuneRunning.COMBAT_LIMIT || !bot.isAlive || bot.combat.inCombat()) return true
        if (addedAsFriend && !isFriend()) {
            if (!removalNotified) {
                removalNotified = true
                BotDirectedNotices.white(bot, player, REMOVED)
            }
            return true
        }
        if (answer == false) {
            PlayerRuneRunning.penalize(this)
            return true
        }
        if (arrived && playerAtAltar()) met = true
        return met && !playerAtAltar()
    }

    fun reply(text: String) {
        if (PlayerRuneRunningTerms.isOutOfEssence(text) && endFromChat(atAltarOnly = false)) return
        if (waitingForReply && answer == null && !shouldEnd()) answer = PlayerRuneRunningTerms.answer(text)
    }

    fun endFromChat(atAltarOnly: Boolean): Boolean {
        if (answer != true || playerEnded || (atAltarOnly && !playerAtAltar())) return false
        playerEnded = true
        sendUpdate("Got it. I'm heading off.")
        return true
    }

    fun allowsTradeWith(other: Player): Boolean = trading && player === other && !shouldEnd() && canTradeHere()

    private fun privateMessage(text: String, compactText: String? = null): Boolean {
        if (!BotDirectedNotices.canContact(bot, player)) return false
        // The native client adds a sender label, and the PM codec accepts at most 80 characters.
        val prefix = "From ${bot.username}:  "
        fun wrap(message: String) =
            BotNoticeLines.wrap(message, firstPrefix = prefix, nextPrefix = prefix, maxCharacters = 80)

        val fullLines = wrap(text)
        val lines = if (compactText != null && fullLines.size > 1) wrap(compactText) else fullLines
        return lines.isNotEmpty() && lines.all { line ->
            val buffer = ByteMessage.raw()
            try {
                StringUtils.packText(line, buffer)
                sendPrivateChat(bot, player, buffer.getBytes(buffer.content().readableBytes()), line)
            } finally {
                buffer.releaseAll()
            }
        }
    }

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
        PlayerRuneRunning.release(this)
        closeTrade()
        bot.navigator.cancel()
        bot.walking.clear()
    }

    override fun snapshot() = null
}
