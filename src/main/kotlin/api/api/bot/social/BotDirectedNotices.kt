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

    fun canContact(bot: Bot, player: Player, allowBotRecipient: Boolean = false): Boolean =
        bot !== player && bot.usernameHash != player.usernameHash && bot.isRealBot() &&
                (!player.isBot || allowBotRecipient && player.isRealBot() && !player.isTemporary && !player.isEventBot) &&
                live(bot) && live(player) &&
                bot.world === player.world && player.usernameHash !in bot.ignores &&
                bot.usernameHash !in player.ignores

    private fun live(player: Player): Boolean = player.state == EntityState.ACTIVE &&
            player.world.getPlayer(player.usernameHash).orElse(null) === player

    fun privateMessage(bot: Bot, player: Player, text: String, compactText: String? = null,
                       allowBotRecipient: Boolean = false): Boolean {
        if (!canContact(bot, player, allowBotRecipient)) return false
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
        val normalized = text.trim().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        val highlights = red.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        val ranges = if (highlights.isEmpty()) emptyList() else {
            Regex(highlights.joinToString("|") { Regex.escape(it) }).findAll(normalized).map { it.range }.toList()
        }
        var offset = 0
        return lines.isNotEmpty() && lines.withIndex().all { (index, line) ->
            val label = if (index == 0) prefix else ""
            if (normalized.getOrNull(offset) == ' ') offset++
            val lineEnd = offset + line.length
            val colored = buildString {
                var cursor = 0
                for (range in ranges) {
                    val start = maxOf(range.first, offset) - offset
                    val end = minOf(range.last + 1, lineEnd) - offset
                    if (start >= end) continue
                    append(line, cursor, start)
                    append("@red@").append(line, start, end).append("@whi@")
                    cursor = end
                }
                append(line, cursor, line.length)
            }
            offset = lineEnd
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
