package engine.bot

import api.predef.*
import api.predef.ext.schedule
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent
import io.luna.game.model.mob.bot.schedule.BotHours

/**
 * Sets how many bots the scheduler aims for at this time of day.
 */
fun followDay() = world.botManager.scheduleService.setOnlineMultiplier(BotHours.share())

if (BotHours.followsDay()) {
    // The scheduler's first pass comes ten seconds after the world starts.
    on(ServerLaunchEvent::class) { followDay() }
    on(ServerReadyEvent::class) { world.schedule(500) { followDay() } }
}
