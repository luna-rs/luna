package api.bot.webwalk.walk

import api.bot.Suspendable.waitFor
import game.skill.magic.teleportSpells.TeleportAction
import game.skill.magic.teleportSpells.TeleportStyle
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Performs one bounded recovery after a trip exhausts its walking attempts. Used only on the game thread.
 *
 * @author lare96
 */
internal object WebWalkRecovery {

    /**
     * Attempts a recovery teleport, preserving the original failure and trip metadata if it cannot finish. A place that no
     * trip leads to is left alone if the bot couldn't leave it again either (see [WebWalker.wouldStrand]), unless its
     * script means to go to such places ([api.bot.script.BotScript.visitsClosedPlaces]).
     * The action is owned here so timeout or coroutine cancellation can stop it without touching other actions.
     */
    suspend fun recover(bot: Bot, destination: Position, radius: Int, result: WebWalkResult): WebWalkResult {
        coroutineContext.ensureActive()
        if (result.success || result.failure !in setOf(WebWalkFailure.NO_ROUTE, WebWalkFailure.EXECUTION)) {
            return result
        }
        if (result.failure == WebWalkFailure.NO_ROUTE && bot.scriptStack.current()?.visitsClosedPlaces != true &&
            WebWalker.wouldStrand(bot, destination)) {
            bot.log("WebWalk: no recovery teleport to $destination, because no trip leads out of it. ${result.message}")
            return result
        }
        // Another walk can have replaced this one while the way out was looked up.
        coroutineContext[WebWalker.WalkIntent]?.ensureCurrent()
        if (bot.state != EntityState.ACTIVE || !bot.isAlive || bot.isLocked || bot.combat.inCombat() ||
            bot.actions.getAll<Action<*>>(ActionType.STRONG).isNotEmpty() ||
            bot.navigator.currentPending?.isDone == false) {
            bot.log("WebWalk: recovery skipped because the bot is busy or unavailable. ${result.message}")
            return result
        }
        if (WebWalker.isWithin(bot.position, destination, radius)) {
            return result.copy(success = true, message = "Arrived before recovery was needed.", failure = null)
        }
        bot.log("WebWalk: fallback teleport from ${bot.position} to $destination after exhausted attempts. ${result.message}")
        var landed = false
        val action = object : TeleportAction(bot, destination = destination,
                                            style = TeleportStyle.SPELLBOOK_TO_STYLE[bot.spellbook] ?: TeleportStyle.REGULAR) {
            override fun onLand() {
                landed = true
            }
        }
        try {
            bot.actions.submit(action)
            if (!action.isFinished) {
                waitFor(LegContext.ACTION_TIMEOUT) { action.isFinished }
            }
            if (action.isFinished && landed && bot.isAlive && !bot.isLocked &&
                WebWalker.isWithin(bot.position, destination, radius)) {
                return result.copy(success = true, failure = null,
                                   message = "Recovered by fallback teleport to $destination. Original failure: ${result.message}")
            }
            bot.log("WebWalk: fallback teleport did not complete at $destination. ${result.message}")
            return result
        } finally {
            if (!action.isFinished) action.interrupt()
        }
    }
}
