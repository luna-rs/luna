package api.bot.social

import api.bot.Suspendable.waitFor
import api.bot.script.BotScript.ActionSafety
import api.predef.*
import engine.trade.tradingWith
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.speech.BotSpeech
import io.luna.game.model.mob.controller.PlayerController
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * A super rare joke from old street chat. An idle bot walks up to a real player, says [LINE] once, follows them for a
 * short while and then goes back to its visit.
 *
 * @author TheLining
 */
object BotGfOffer {

    /**
     * The only thing the bot says.
     */
    private const val LINE = "Are you looking for a gf? 25k."

    /**
     * The chance each time an idle bot's script cycles, about every second and a half. Only a few bots in 300 idle at
     * once, so a player is rarely near one.
     */
    private const val CHANCE = 0.001

    /**
     * How long the whole world waits between offers. It outlasts any follow, so two bots never do this at once.
     */
    private val COOLDOWN = 6.hours

    /**
     * How close a player must be to be picked.
     */
    private const val RADIUS = 8

    /**
     * How long the bot tries to walk up to the player before it gives up without a word.
     */
    private val WALK_UP_LIMIT = 15.seconds

    /**
     * How many seconds the bot follows the player after speaking.
     */
    private val FOLLOW_SECONDS = 15..30

    /**
     * When the next offer may start, in epoch milliseconds.
     */
    private var nextOffer = 0L

    /**
     * Rolls for an offer from an idle bot. The bot's script carries it out on its next cycle.
     */
    fun consider(bot: Bot) {
        val now = System.currentTimeMillis()
        if (!rand(CHANCE) || now < nextOffer || bot.isEventBot || bot.preferences.isKid ||
            !BotConversations.available(bot)) return
        val player = bot.localHumans.filter {
            it.isWithinDistance(bot, RADIUS) && !it.overlays.hasWindow() && canFollow(bot, it)
        }.randomOrNull() ?: return
        if (BotSocialInteractions.claim(listOf(bot), Offer(bot, player))) {
            nextOffer = now + COOLDOWN.inWholeMilliseconds
        }
    }

    /**
     * Whether both are free: neither fighting, and the player in sight, not teleporting and in the ordinary world. The
     * Wilderness and minigames replace a player's primary controller.
     */
    private fun canFollow(bot: Bot, player: Player): Boolean =
        BotDirectedNotices.canContact(bot, player) && ActionSafety.NON_COMBAT.allows(bot) &&
            bot.combat.target == null && bot.reflex.activeReflex == null && bot.tradingWith == -1 &&
            !bot.overlays.hasWindow() && player.isViewableFrom(bot) && player.isAlive && !player.isLocked &&
            !player.combat.inCombat() && player.combat.target == null && player.dynamicMap == null &&
            player.controllers.primary.javaClass == PlayerController::class.java

    /**
     * One bot's offer to one player.
     *
     * @author TheLining
     */
    private class Offer(private val bot: Bot, private val player: Player) : BotSocialInteractions.Session {
        private val script = bot.scriptStack.current()
        private var ended = false

        override fun valid(): Boolean = !ended && bot.scriptStack.current() === script &&
            script?.isRunning() == true && canFollow(bot, player)

        override suspend fun participate(bot: Bot) {
            try {
                // Follow takes no path around obstacles, so the bot walks up first.
                bot.navigator.navigate(player, true)
                if (!waitFor(WALK_UP_LIMIT) { !valid() || bot.isWithinDistance(player, 2) } || !valid()) return
                bot.speechStack.pushHead(BotSpeech(LINE, 0))
                bot.navigator.followPlayer(player)
                waitFor(rand(FOLLOW_SECONDS).seconds) { !valid() }
            } finally {
                close()
            }
        }

        override fun close() {
            if (ended) return
            ended = true
            if (bot.navigator.currentTarget === player) {
                bot.navigator.cancel()
                bot.walking.clear()
            }
            BotSocialInteractions.release(listOf(bot), this)
        }
    }
}
