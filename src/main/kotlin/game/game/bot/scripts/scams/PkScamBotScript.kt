package game.bot.scripts.scams

import api.bot.isRealBot

import api.bot.social.BotSocialInteractions
import api.bot.social.BotWildernessLures
import api.bot.zone.SubZone
import api.predef.world
import engine.bot.speech.BotScamSpeechPool
import engine.bot.speech.BotScamSpeechPool.ScamSpeech
import game.bot.scripts.IdleBotScript
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.speech.BotSpeech

/**
 * Recruits available bots at Edgeville for a Wilderness lure. The scammer owns the invitation and leads the walk;
 * ordinary PK outings find the revealed victim through their local target searches.
 *
 * @author lare96
 */
class PkScamBotScript(bot: Bot, deadline: Long) :
    IdleBotScript(bot, SubZone.EDGEVILLE_MARKETPLACE, deadline) {

    override suspend fun init(resumed: Boolean): Boolean {
        if (!bot.preferences.isScammer) return true
        return super.init(resumed)
    }

    override fun snapshot(): IdleData? = null

    override fun considerConversation() {
        val victim = world.locator.findViewablePlayers(bot) {
            it.isRealBot() && it !== bot && it.isWithinDistance(bot, 8) && BotWildernessLures.canRecruit(it)
        }.filterIsInstance<Bot>().shuffled().firstOrNull { BotWildernessLures.approach(bot, it) }
        if (victim == null && !BotSocialInteractions.engaged(bot)) {
            BotScamSpeechPool.take(bot, ScamSpeech.LURE_ADVERT)?.let { bot.speechStack.push(BotSpeech(it, 4)) }
        }
    }
}
