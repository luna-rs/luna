package api.bot.social

import api.bot.isRealBot
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.net.msg.out.GameChatboxMessageWriter
import io.luna.util.logging.LoggingSettings.FileOutputType
import java.nio.charset.StandardCharsets

/**
 * Sends directed bot messages through the native chatbox without involving a trade screen.
 *
 * @author lare96
 */
internal object BotDirectedNotices {
    fun acceptsTradingRequests(player: Player): Boolean = player.privacyOptions.trade != PrivacyMode.OFF

    fun canContact(bot: Bot, player: Player): Boolean =
        bot !== player && bot.usernameHash != player.usernameHash && bot.isRealBot() && !player.isBot && live(bot) && live(player) &&
                bot.world === player.world && player.usernameHash !in bot.ignores &&
                bot.usernameHash !in player.ignores

    private fun live(player: Player): Boolean = player.state == EntityState.ACTIVE &&
            player.world.getPlayer(player.usernameHash).orElse(null) === player

    fun white(bot: Bot, player: Player, text: String): Boolean {
        val prefix = "${bot.username}: "
        val lines = BotNoticeLines.wrap(text, firstPrefix = prefix.length)
        return lines.isNotEmpty() && lines.withIndex().all { (index, line) ->
            val label = if (index == 0) prefix else ""
            send(bot, player, "@whi@$label$line@bla@", "$label$line")
        }
    }

    fun send(bot: Bot, player: Player, packetText: String, logText: String = packetText,
             allowed: () -> Boolean = { true }): Boolean {
        if (packetText.isBlank() || '\n' in packetText || '\r' in packetText ||
            packetText.toByteArray(StandardCharsets.ISO_8859_1).size + 1 > 255 ||
            !canContact(bot, player) || !allowed()) return false
        player.queue(GameChatboxMessageWriter(packetText))
        val log = FileOutputType.CHAT
        log.level?.let { log.logger.log(it, "{} --> {}: {}", bot.username, player.username, logText) }
        return true
    }
}
