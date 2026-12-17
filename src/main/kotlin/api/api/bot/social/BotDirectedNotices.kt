package api.bot.social

import api.bot.isRealBot
import engine.player.chat.sendPrivateChat
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType
import io.luna.net.codec.ByteMessage
import io.luna.net.msg.out.GameChatboxMessageWriter
import io.luna.util.StringUtils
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

    fun privateMessage(bot: Bot, player: Player, text: String, compactText: String? = null): Boolean {
        if (!canContact(bot, player)) return false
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

    fun white(bot: Bot, player: Player, text: String, red: List<String> = emptyList()): Boolean {
        val prefix = "${bot.username}: "
        val lines = BotNoticeLines.wrap(text, firstPrefix = prefix)
        return lines.isNotEmpty() && lines.withIndex().all { (index, line) ->
            val label = if (index == 0) prefix else ""
            val colored = red.fold(line) { rendered, phrase -> rendered.replace(phrase, "@red@$phrase@whi@") }
            send(bot, player, "@whi@$label$colored@bla@", line)
        }
    }

    fun send(bot: Bot, player: Player, packetText: String, logText: String = packetText,
             allowed: () -> Boolean = { true }): Boolean {
        if (packetText.isBlank() || '\n' in packetText || '\r' in packetText ||
            packetText.toByteArray(StandardCharsets.ISO_8859_1).size + 1 > 255 ||
            !canContact(bot, player) || !allowed()) return false
        player.queue(GameChatboxMessageWriter(packetText))
        bot.logManager.logCommunication(CommunicationType.GENERIC, logText, player)
        return true
    }
}
