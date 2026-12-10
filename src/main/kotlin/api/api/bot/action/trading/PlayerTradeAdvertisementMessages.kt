package api.bot.action.trading

import api.bot.social.BotDirectedNotices
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot

/**
 * Delivers directed bot trade notices through the game-message packet on the game thread.
 *
 * Current sessions, Trade/compete access and both ignore lists are checked immediately before delivery. Public and
 * private chat settings do not control these notices. The client retains their sender for its Trade/compete filter.
 *
 * @author lare96
 */
object PlayerTradeAdvertisementMessages {

    /**
     * Tests the recipient's current Trade/compete setting without changing either player's friendships.
     */
    fun allowsTrade(bot: Bot, recipient: Player): Boolean = when (recipient.privacyOptions.trade) {
        PrivacyMode.ON -> true
        PrivacyMode.FRIENDS -> bot.usernameHash in recipient.friends
        else -> false
    }

    /**
     * Sends one complete counteroffer without truncating its price or quantity.
     *
     * @param text Trusted, formatted counteroffer text within the client's eighty-character message limit.
     * @return Whether a trade-notice packet was queued to the current human recipient.
     */
    fun counteroffer(bot: Bot, recipient: Player, text: String): Boolean {
        if (text.isBlank() || text.length > 80) return false
        return notice(bot, recipient, "@blu@${bot.username}: $text@bla@")
    }

    /**
     * Sends one complete formatted notice using the client's nonclickable trade-message category.
     *
     * @param text Trusted complete display text, including the sender's name and any color tags.
     * @return Whether the notice was queued without truncation to the current human recipient.
     */
    fun notice(bot: Bot, recipient: Player, text: String): Boolean {
        return text.isNotBlank() &&
                BotDirectedNotices.send(bot, recipient, "${bot.username}:$text:tradeinfo:", text) {
                    allowsTrade(bot, recipient)
                }
    }
}
