package game.bot.scripts

import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.trading.BotTradeRequestStage
import api.bot.action.trading.RuneRunningTrade
import api.bot.script.BotScript
import api.bot.social.BotDirectedNotices
import api.bot.social.BotNoticeLines
import api.predef.ext.*
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import engine.player.chat.sendPrivateChat
import engine.trade.ConfirmTradeInterface
import engine.trade.OfferTradeInterface
import engine.trade.canStartTrade
import engine.trade.tradingWith
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.Direction
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.net.codec.ByteMessage
import io.luna.util.StringUtils
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Runs a single, session-local paid arrangement with one real player.
 *
 * @author lare96
 */
internal class PlayerRuneRunnerBotScript(bot: Bot, val player: Player, private val altar: Altar) : BotScript(bot) {
    private companion object {
        val GREETINGS = listOf("Yo", "Hey", "Sup", "Hi", "Howdy", "Yoooo", "Lol", "Hiii", "Heyyy")
        val TAGS = listOf("no", "nah", "nahh", "not", "nott", "nope", "naa", "na")
        const val ADD_AND_REPLY = "Please add me as a friend and respond yes or no. I'll wait 30 seconds."
        const val REPLY_PROMPT = "Please respond yes or no. I'll wait 30 seconds."
        const val EXPIRED = "My offer expired. Ask at the marketplace again for another runner."
        const val REMOVED = "You removed me as a friend, so I'll assume you don't need my services anymore."
    }

    private val altarName = altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }
    private val supplies = RuneRunningSupplies(bot, altar, RuneRunningCoordinator.essence(altar))
    private val accessItem = supplies.ownedAccessItem()
    private val inside = accessItem != null
    private val fee = bot.personality.let { PlayerRuneRunningTerms.quote(altar, it.kindness, it.intelligence, inside) }
    private var waitingForFriend = false
    private var waitingForReply = false
    private var addedAsFriend = false
    private var answer: Boolean? = null
    private var arrived = false
    private var met = false
    private var trading = false
    private var removalNotified = false

    override val actionSafety = ActionSafety.NONE
    override val allowsCombatResponse = false

    override fun allowsLoot(item: GroundItem): Boolean = false

    override suspend fun init(resumed: Boolean): Boolean {
        if (resumed || shouldEnd()) return true
        addedAsFriend = isFriend()
        if (canQuote() && !sendQuote()) return true
        if (!waitingForReply) {
            val message = "If you would like me to be a rune runner for you at $altarName altar, please add me as a friend."
            val privacy = if (player.privacyOptions.privateChat == PrivacyMode.OFF) {
                " Set Private chat to Friends or On."
            } else ""
            if (!BotDirectedNotices.white(bot, player, "$message$privacy I'll wait 30 seconds.")) return true
        }
        if (!addedAsFriend || !waitingForReply) {
            waitingForFriend = true
            if (!waitFor(30.seconds) { shouldEnd() || readyForReply() }) {
                expireOffer()
                return true
            }
            waitingForFriend = false
        }
        if (shouldEnd()) return true
        waitFor(30.seconds) { shouldEnd() || answer != null }
        if (shouldEnd()) return true
        if (answer != true) {
            expireOffer()
            return true
        }

        val meetingSpot = if (inside) "inside" else "outside"
        val confirmation = "I'll get my supplies and meet you $meetingSpot the $altarName altar."
        if (!privateMessage(confirmation)) BotDirectedNotices.white(bot, player, confirmation)

        return !supplies.prepare(accessItem, acquire = true, canContinue = { !shouldEnd() })
    }

    override suspend fun run(): Boolean {
        if (shouldEnd() || !supplies.walkToAltar(inside) || shouldEnd()) return true
        if (!arrived) {
            arrived = true
            val message = "I'm here at the $altarName altar."
            if (!privateMessage(message)) BotDirectedNotices.white(bot, player, message)
            if (!waitFor(10.minutes) { shouldEnd() || playerAtAltar() } || shouldEnd()) return true
            met = true
        }

        while (!shouldEnd() && !canTradeHere()) delay(1.seconds)
        if (shouldEnd()) return true
        trading = true
        try {
            val stage = withTimeoutOrNull(10.minutes) {
                while (!shouldEnd()) {
                    if (canTradeHere()) {
                        val opened = bot.overlays[OfferTradeInterface::class]?.other === player
                        if (opened || bot.canStartTrade() && player.canStartTrade() && standApart()) {
                            val trade = BotTradeRequestStage(bot, player).sendAndAwaitPlayer {
                                !shouldEnd() && canTradeHere() && bot.position != player.position
                            }
                            if (trade != null) return@withTimeoutOrNull trade
                        }
                    }
                    delay(1.seconds)
                }
                null
            } ?: return true

            val paid = RuneRunningTrade.deliver(bot, player, stage, Item(supplies.essenceId, BATCH), Item(COINS, fee)) {
                !shouldEnd() && canTradeHere()
            }
            if (!paid) {
                delay(5.seconds)
                return shouldEnd()
            }
        } finally {
            trading = false
            closeTrade()
        }
        return shouldEnd() || !supplies.nextLoad()
    }

    fun friendAdded() {
        if (!waitingForFriend || shouldEnd()) return
        addedAsFriend = true
        if (!waitingForReply) {
            if (canQuote()) sendQuote()
        } else if (answer == null) {
            BotDirectedNotices.white(bot, player, REPLY_PROMPT)
        }
    }

    private fun readyForReply(): Boolean {
        if (!waitingForReply && canQuote()) sendQuote()
        return addedAsFriend && waitingForReply
    }

    private fun sendQuote(): Boolean {
        val question = "${GREETINGS.random()}, you need a runner at $altarName altar or ${TAGS.random()}?"
        if (!privateMessage("$question I charge ${fee}gp per run.")) return false
        waitingForReply = true
        BotDirectedNotices.white(bot, player, if (addedAsFriend) REPLY_PROMPT else ADD_AND_REPLY)
        return true
    }

    private fun expireOffer() {
        waitingForFriend = false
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

    private fun canTradeHere(): Boolean =
        if (inside) PlayerRuneRunningTerms.inside(altar, player.position)
        else PlayerRuneRunningTerms.outside(altar, player.position)

    private fun standApart(): Boolean {
        val tile = bot.position
        if (tile != player.position) return true
        if (bot.walking.isEmpty && !bot.navigator.isActive) {
            Direction.NESW.any { direction ->
                val next = tile.translate(1, direction)
                val staysAtMeeting = if (inside) PlayerRuneRunningTerms.inside(altar, next)
                    else PlayerRuneRunningTerms.outside(altar, next)
                staysAtMeeting && bot.navigator.step(direction, false)
            }
        }
        return false
    }

    fun shouldEnd(): Boolean {
        if (!BotDirectedNotices.canContact(bot, player) || !BotDirectedNotices.acceptsTradingRequests(player) ||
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
        if (waitingForReply && answer == null && !shouldEnd()) answer = PlayerRuneRunningTerms.answer(text)
    }

    fun allowsTradeWith(other: Player): Boolean = trading && player === other && !shouldEnd() && canTradeHere()

    private fun privateMessage(text: String): Boolean {
        if (!BotDirectedNotices.canContact(bot, player)) return false
        // The native client adds a sender label, and the PM codec accepts at most 80 characters.
        val prefix = "From ${bot.username}:  "
        val lines = BotNoticeLines.wrap(text, firstPrefix = prefix, nextPrefix = prefix, maxCharacters = 80)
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
