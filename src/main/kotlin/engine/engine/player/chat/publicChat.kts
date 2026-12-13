package engine.player.chat

import api.predef.*
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.ChatEvent
import io.luna.game.model.mob.block.Chat
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType
import io.luna.util.logging.LoggingSettings.FileOutputType

/**
 * An asynchronous logger that will handle chat logs.
 */
val logger = FileOutputType.CHAT.logger

/**
 * The `CHAT` logging level.
 */
val chat = FileOutputType.CHAT.level

/**
 * Sends the chat update block.
 */
on(ChatEvent::class, EventPriority.HIGH) {
    plr.chat(Chat(message, color, plr.rights.clientValue, effect))
    val bot = plr as? Bot
    bot?.speechStack?.acknowledgeSpeech(unpackedMessage)
    if (bot != null && bot.isBot) {
        bot.logManager.logCommunication(CommunicationType.CHAT, unpackedMessage, null)
    } else {
        logger.log(chat, "{}: {}", plr.username, unpackedMessage)
    }
}
