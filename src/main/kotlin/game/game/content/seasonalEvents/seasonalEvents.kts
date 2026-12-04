package game.content.seasonalEvents

import api.predef.*
import api.predef.ext.schedule
import io.luna.Luna
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerShutdownEvent
import java.time.Instant
import kotlin.time.Duration.Companion.minutes

/**
 * Loads the persisted seasonal event data.
 */
on(ServerLaunchEvent::class) {
    if (Luna.settings().events().enabled()) {
        taskPool.execute {
            try {
                SeasonalEventPersistence.load()
            } catch (failure: Exception) {
                logger.error("Seasonal events could not load their saved state.", failure)
            }
        }
    }
}

/**
 * Starts the seasonal event scheduling task.
 *
 * - Updates seasonal event state and handles item drops.
 * - Saves persistent data to the disk when needed.
 */
on(ServerReadyEvent::class) {
    val votersDayFlags = VotersDayFlags(world)
    votersDayFlags.refresh(Instant.now())
    world.schedule(1) { votersDayFlags.refresh(Instant.now()) }

    if (SeasonalEventPersistence.loaded) {
        world.schedule(1.minutes, instant = true) { SeasonalEventScheduler.update() }
        world.schedule(5.minutes) { SeasonalEventPersistence.save() }
    }
}

on(ServerShutdownEvent::class) {
    SeasonalEventPersistence.flush(taskPool)
}

useItem(ChristmasCracker.ID).onPlayer {
    ChristmasCracker.pull(plr, targetPlr, usedItemIndex)
}
