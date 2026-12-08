package game.bot.scripts

import api.bot.action.eating.PvmEating
import api.bot.script.ReflexBotScript
import game.content.duelArena.DuelArena
import game.content.fightCave.FightCaveController
import game.content.fightPit.FightPitController
import game.content.pestControl.PestControl
import io.luna.game.model.mob.bot.Bot

/**
 * Eats whenever the bot is nervous about its hitpoints and has food, whatever it is doing.
 *
 * A script that eats for itself through [PvmEating] is watching the bot's hitpoints, so this reflex leaves the food to
 * it. Interrupting would pause that script and hand its fight to the combat reflex. Once the script stops checking,
 * this reflex looks after the bot again. A bot on a walk between places eats as it walks. Duel Arena, Fight Cave and
 * Pest Control sessions own their eating decisions.
 *
 * @author lare96
 */
class EatFoodReflexScript(bot: Bot) : ReflexBotScript(bot) {
    private val inventoryActions = bot.actionHandler.inventory

    // Eating doesn't stop a player walking, and a bot that stops for a monster on the road stays in its reach.
    override val keepsWalking = true

    override fun shouldReact(): Boolean {
        if (DuelArena.session(bot) != null ||
            bot.scriptStack.current() is FightCaveBotScript && bot.controllers.primary is FightCaveController ||
            bot.scriptStack.current() is PestControlBotScript && PestControl.round.playing(bot) ||
            bot.scriptStack.current() is FightPitBotScript && bot.controllers.primary is FightPitController) return false
        return !PvmEating.isAttending(bot) && bot.emotions.isNervousAboutHp && inventoryActions.hasAnyFood()
    }

    override suspend fun run(): Boolean {
        inventoryActions.eatAnyFood()
        return !bot.emotions.isNervousAboutHp || !inventoryActions.hasAnyFood()
    }
}
