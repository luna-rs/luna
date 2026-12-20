package engine.player

import api.predef.*
import api.predef.ext.schedule
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.mob.Player

/**
 * Determines if [plr] has an active action significant enough to keep them online.
 */
private fun hasSignificantAction(plr: Player): Boolean {
    for (action in plr.actions.getAll<Action<*>>()) {
        when(action.actionType) {
            ActionType.NORMAL, ActionType.STRONG, ActionType.WEAK -> return true
            else -> continue
        }
    }
    return false
}

/**
 * Logs the player out after some inactivity.
 */
fun checkIdle(plr: Player) {
    if (plr.isBot) return
    val idleTimer = plr.idleTimer
    if (plr.controllers.primary.isSpectator || hasSignificantAction(plr)) {
        idleTimer.reset()
        return
    }
    if (!idleTimer.isRunning) {
        idleTimer.start()
    }
    if (idleTimer.duration.toMinutes() >= 5 && !plr.combat.inCombat()) {
        plr.logout(false)
    }
}

on(ServerLaunchEvent::class) {
    world.schedule(10) {
        for (player in world.players) checkIdle(player)
    }
}
