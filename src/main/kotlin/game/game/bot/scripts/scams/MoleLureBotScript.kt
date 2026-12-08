package game.bot.scripts.scams

import api.bot.isRealBot
import api.bot.social.BotMoleLures
import api.bot.zone.SubZone
import api.predef.world
import game.bot.scripts.IdleBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * Offers a fake Giant Mole duo from Falador Park during an ordinary scammer's social visit.
 *
 * @author lare96
 */
class MoleLureBotScript(bot: Bot, deadline: Long) :
    IdleBotScript(bot, SubZone.FALADOR_PARK_MARKETPLACE, deadline) {

    override suspend fun init(resumed: Boolean): Boolean =
        if (BotMoleLures.canGuide(bot)) super.init(resumed) else true

    override fun snapshot(): IdleData? = null

    override fun considerConversation() {
        world.locator.findViewablePlayers(bot) { it.isRealBot() && it !== bot && it.isWithinDistance(bot, 8) }
            .filterIsInstance<Bot>().shuffled().firstOrNull { BotMoleLures.approach(bot, it) }
    }
}
