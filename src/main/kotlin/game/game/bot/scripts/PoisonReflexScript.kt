package game.bot.scripts

import api.bot.action.BotJungleCure
import api.bot.action.BotCombatActionHandler
import api.bot.action.eating.PvmEating
import api.bot.script.BotScript.ActionSafety
import api.bot.script.ReflexBotScript
import api.predef.world
import game.content.duelArena.DuelArena
import game.content.fightCave.FightCaveController
import game.content.fightPit.FightPitController
import game.content.pestControl.PestControl
import io.luna.game.model.mob.bot.Bot

/**
 * Deals with poison the way a player does, whatever the bot is doing. It drinks a cure that it carries, once no window
 * is open, so it never breaks into banking or a dialogue. When it carries
 * none and the poison would outlast its health and food, it sends the bot to its bank for one, once for each poisoning
 * (see [FetchCureBotScript]).
 *
 * Fighting scripts drink their own cures, so the reflex waits until the bot is out of combat, and leaves a bot whose
 * script eats for itself alone, as [EatFoodReflexScript] does. Duel Arena, Fight Cave, Fight Pit and Pest Control
 * sessions own their supplies.
 *
 * @author TheLining
 */
class PoisonReflexScript(bot: Bot) : ReflexBotScript(bot) {

    private companion object {

        /**
         * The ticks between tries of a carried cure.
         */
        const val RETRY_TICKS = 10
    }

    /**
     * Whether the bot has been sent to its bank for this poisoning.
     */
    private var fetched = false

    /**
     * The tick from which the bot tries its carried cure again. A bot can forget to drink for a while (see
     * [api.bot.action.BotPotionActionHandler]), and shouldn't break off its work every tick meanwhile.
     */
    private var drinkAt = 0L

    override val keepsWalking get() = BotCombatActionHandler.isRuneRunner(bot) && BotJungleCure.carries(bot)

    override fun shouldReact(): Boolean {
        if (!bot.status.isPoisoned() || bot.status.isAntiPoison()) {
            fetched = false
            return false
        }
        if (DuelArena.session(bot) != null ||
            bot.scriptStack.current() is FightCaveBotScript && bot.controllers.primary is FightCaveController ||
            bot.scriptStack.current() is PestControlBotScript && PestControl.round.playing(bot) ||
            bot.scriptStack.current() is FightPitBotScript && bot.controllers.primary is FightPitController ||
            PvmEating.isAttending(bot) || !ActionSafety.NON_COMBAT.allows(bot) || bot.overlays.hasWindow()) {
            return false
        }
        if (BotJungleCure.carries(bot)) {
            return world.currentTick >= drinkAt
        }
        return !BotCombatActionHandler.isRuneRunner(bot) && !fetched &&
            bot.scriptStack.current() !is FetchCureBotScript && FetchCureBotScript.outlasts(bot)
    }

    override suspend fun run(): Boolean {
        if (!shouldReact()) return true
        if (BotJungleCure.carries(bot)) {
            drinkAt = world.currentTick + RETRY_TICKS
            handler.potions.drink(fighting = false, dragons = false)
        } else {
            fetched = true
            bot.scriptStack.pushHead(FetchCureBotScript(bot))
        }
        return true
    }
}
