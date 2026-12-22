package engine.bot.speech

import api.bot.isRealBot
import api.bot.social.BotFriendships
import api.predef.ext.*
import api.predef.rand
import com.google.common.base.Ticker
import com.google.common.cache.CacheBuilder
import engine.bot.speech.BotGreetings.lastGreetedBy
import engine.bot.speech.BotReactionSpeechPool.ReactionSpeech
import engine.player.chat.sendPrivateChat
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import java.util.concurrent.TimeUnit

/**
 * A bot saying hi in private to a real player who is its friend and has just logged in.
 *
 * Only one of the friends writes, and one player hears from them at most once every two hours. Game thread only.
 *
 * @author cbartram
 */
internal class BotFriendMessages(ticker: Ticker = Ticker.systemTicker(),
                                 private val roll: () -> Boolean = { rand(0.6) }) {

    companion object {
        val live = BotFriendMessages()

        /**
         * How many ticks a friend takes to notice the login and type.
         */
        private val DELAY_TICKS = 10..30
    }

    private val recent = CacheBuilder.newBuilder().ticker(ticker).expireAfterWrite(2, TimeUnit.HOURS)
        .build<Long, Unit>()

    /**
     * Has a friend of [player] write to them in a moment, if one is online and feels like it.
     */
    fun onLogin(player: Player) {
        if (player.isBot || player.friends.isEmpty() || recent.getIfPresent(player.usernameHash) != null) return
        val friend = friendsOf(player).randomOrNull() ?: return
        if (!roll()) return
        recent.put(player.usernameHash, Unit)
        player.world.scheduleOnce(DELAY_TICKS.random()) { greet(friend, player) }
    }

    /**
     * Sends the message, unless either has gone or cannot talk any more.
     *
     * @return Whether it was sent.
     */
    internal fun greet(friend: Bot, player: Player): Boolean {
        if (player.state != EntityState.ACTIVE || !canWrite(friend, player)) return false
        friend.lastGreetedBy = BotGreetings.shortName(player.username)
        val text = BotReactionSpeechPool.take(friend, ReactionSpeech.FRIEND_LOGIN) ?: return false
        return sendPrivateChat(friend, player, text)
    }

    internal fun friendsOf(player: Player): List<Bot> = player.friends.mapNotNull { name ->
        (player.world.getPlayer(name).orElse(null) as? Bot)?.takeIf { canWrite(it, player) }
    }

    private fun canWrite(bot: Bot, player: Player): Boolean = bot.isRealBot() && !bot.isEventBot &&
        bot.state == EntityState.ACTIVE && bot.isAlive && !bot.isMuted && !bot.speechStack.isAllDisabled &&
        bot.combat.target !is Player && bot.usernameHash in player.friends && BotFriendships.areFriends(bot, player)
}
