package api.bot.boss

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.zone.SubZone
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.io.BotOutputMessageHandler.ChatColor
import io.luna.game.model.mob.bot.io.BotOutputMessageHandler.ChatEffect
import io.luna.game.model.mob.bot.speech.BotSpeechPool
import java.util.Locale

/**
 * Configured recruitment phrases repeated with stable trade-style wording and chat formatting. Calls only send
 * public speech and yells; the outing registry owns membership, readiness and departure independently of the text.
 *
 * @author lare96
 */
object BossOutingSpeechPool : BotSpeechPool<BossOutingSpeechPool.Speech>("boss_outings.jsonc", Speech::class.java) {
    private var Bot.advertisement: Advertisement? by Attr.nullableObj(Advertisement::class)

    /**
     * Recruitment speech contexts stored in the shared phrase-pool format.
     *
     * @author lare96
     */
    enum class Speech { INVITATION, YELL }

    /**
     * How long a host waits before it yells for the same party again.
     */
    const val YELL_REPEAT_MILLIS = 4 * 60_000L

    /**
     * How long hosts leave the yell channel alone after any of them used it, before one repeats its yell.
     */
    const val YELL_SPACING_MILLIS = 60_000L

    private var Bot.yelledFor: BossOutings.Session? by Attr.nullableObj(BossOutings.Session::class)
    private var Bot.nextYellAt by Attr.long()
    private var channelFreeAt = 0L

    /**
     * One bot's current autotyping configuration and next delivery time; never persisted with the character.
     *
     * @author lare96
     */
    private class Advertisement(val session: BossOutings.Session, val target: BossTarget,
                                val needed: Int, val text: String, val color: ChatColor,
                                val effect: ChatEffect, var nextAt: Long = 0, var queuedAt: Long? = null)

    /**
     * Recognizes only this session's recent successfully queued invitation after native unpacking has removed
     * chat formatting. Public-chat routing already supplies lowercase text; ordinary reactions cannot recruit.
     */
    fun matchesAdvertisement(bot: Bot, text: String): Boolean {
        val advertisement = bot.advertisement ?: return false
        val queued = advertisement.queuedAt ?: return false
        val membership = BossOutings.member(bot) ?: return false
        return membership.session === advertisement.session && membership.session.host === bot &&
            membership.phase == BossOutings.Phase.RECRUITING &&
            System.currentTimeMillis() - queued in 0..15_000 &&
            text.trim().lowercase(Locale.ROOT) == advertisement.text.trim().lowercase(Locale.ROOT)
    }

    /**
     * Repeats a real recruiting session's invitation at a finite interval. Failed delivery retains its cooldown,
     * and the next call can never manufacture a replacement group or count unprepared companions.
     */
    fun advertise(bot: Bot, target: BossTarget, needed: Int): Boolean {
        val member = BossOutings.member(bot) ?: return false
        if (member.session.host !== bot || member.target != target || member.phase != BossOutings.Phase.RECRUITING ||
            !member.prepared || !member.session.bank.area.contains(bot.position) || needed <= 0) return false
        val old = bot.advertisement
        val current = if (old != null && old.session === member.session && old.target == target && old.needed == needed) old else {
            val phrase = take(bot, Speech.INVITATION) ?: return false
            Advertisement(member.session, target, needed,
                phrase.replace("{boss}", bossName(target)).replace("{needed}", needed.toString()),
                ChatColor.entries.random(), listOf(ChatEffect.NONE, ChatEffect.WAVE, ChatEffect.WAVE_2,
                    ChatEffect.SHAKE, ChatEffect.SLIDE).random(), old?.nextAt ?: 0).also { bot.advertisement = it }
        }
        val now = System.currentTimeMillis()
        if (now < current.nextAt) return false
        current.nextAt = now + (6_000L..10_000L).random()
        return bot.output.chat(current.text, current.color, current.effect).also {
            current.queuedAt = if (it) now else null
        }
    }

    /**
     * Yells to every player in the world that this host's party gathers at its meeting bank, so that they can come
     * along. Only a prepared host at the bank yells: once when the party opens, which holds the
     * party at the bank for a while, and then every [YELL_REPEAT_MILLIS] if no host yelled in the last
     * [YELL_SPACING_MILLIS]. Players who come along take no place in the party, so the text names no number.
     */
    fun yell(bot: Bot, now: Long = System.currentTimeMillis()): Boolean {
        val member = BossOutings.member(bot) ?: return false
        val session = member.session
        if (session.host !== bot || session.phase != BossOutings.Phase.RECRUITING || !member.prepared ||
            !session.bank.area.contains(bot.position) ||
            bot.yelledFor === session && (now < bot.nextYellAt || now < channelFreeAt)) return false
        val text = take(bot, Speech.YELL)?.let { yellText(it, session.target, session.bank) } ?: return false
        if (!bot.world.yellChat.sendFromBot(bot, text)) return false
        BossOutings.holdForPlayers(session)
        bot.yelledFor = session
        bot.nextYellAt = now + YELL_REPEAT_MILLIS
        channelFreeAt = now + YELL_SPACING_MILLIS
        return true
    }

    /**
     * Fills in the boss and the meeting bank of a yell.
     */
    internal fun yellText(phrase: String, target: BossTarget, bank: SubZone): String =
        phrase.replace("{boss}", bossName(target)).replace("{bank}", bankName(bank))

    private fun bossName(target: BossTarget): String = when (target) {
        BossTarget.MOLE -> "Giant Mole"
        BossTarget.KBD -> "KBD"
        BossTarget.CHAOS_ELEMENTAL -> "Chaos Elemental"
        BossTarget.KALPHITE_QUEEN -> "Kalphite Queen"
    }

    private fun bankName(bank: SubZone): String = when (bank) {
        SubZone.FALADOR_EAST_BANK -> "Falador east bank"
        SubZone.EDGEVILLE_MAIN -> "Edgeville bank"
        SubZone.VARROCK_MARKETPLACE -> "Varrock west bank"
        SubZone.AL_KHARID_BANK -> "Al Kharid bank"
        else -> error("$bank is no meeting bank.")
    }
}
