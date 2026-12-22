package engine.player.chat

import game.bot.scripts.PlayerRuneRunning
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType
import io.luna.net.codec.ByteMessage
import io.luna.net.msg.out.PrivateChatMessageWriter
import io.luna.util.StringUtils
import io.luna.util.logging.LoggingSettings.FileOutputType

/**
 * Queues a native private message if the recipient's ignore list and private chat setting allow the sender.
 *
 * @return Whether the message was queued.
 */
internal fun sendPrivateChat(sender: Player, recipient: Player, message: ByteArray, unpackedMessage: String): Boolean {
    val senderHash = sender.usernameHash
    if (senderHash in recipient.ignores) return false
    when (recipient.privacyOptions.privateChat) {
        PrivacyMode.OFF -> return false
        PrivacyMode.FRIENDS -> if (senderHash !in recipient.friends) return false
        else -> Unit
    }

    recipient.queue(PrivateChatMessageWriter(senderHash, message, sender.rights))
    if (sender is Bot && sender.isBot) {
        sender.logManager.logCommunication(CommunicationType.PM, unpackedMessage, recipient)
    } else {
        val log = FileOutputType.PRIVATE_MESSAGE
        log.level?.let { log.logger.log(it, "{} --> {}: {}", sender.username, recipient.username, unpackedMessage) }
    }
    PlayerRuneRunning.reply(sender, recipient, unpackedMessage)
    return true
}

/**
 * Packs [text] and sends it as a private message, as far as the recipient's settings allow the sender.
 *
 * @return Whether the message was queued.
 */
internal fun sendPrivateChat(sender: Player, recipient: Player, text: String): Boolean {
    val buffer = ByteMessage.raw()
    val packed = try {
        StringUtils.packText(text, buffer)
        buffer.getBytes(buffer.content().readableBytes())
    } finally {
        buffer.releaseAll()
    }
    return sendPrivateChat(sender, recipient, packed, text)
}
