package game.content.seasonalEvents

import api.bot.zone.SubZone
import api.predef.ext.addItem
import api.predef.ext.schedule
import api.predef.rand
import api.predef.world
import com.google.common.collect.HashMultiset
import io.luna.Luna
import io.luna.game.model.item.Item
import java.time.MonthDay
import java.util.Collections
import kotlin.time.Duration.Companion.minutes

/**
 * Schedules seasonal events and distributes their items across the world.
 * Each active event keeps its own wave timer and persistent pickup quota.
 *
 * @author lare96
 */
object SeasonalEventScheduler {

    /**
     * The maximum number of table rolls and tile attempts combined in each minute of a wave.
     */
    private const val WAVE_STEPS_PER_BATCH = 8

    private val settings = Luna.settings().events()
    private val activeEvents = HashMultiset.create<SeasonalEvent>()
    private var waveRunning = false

    /**
     * Checks event activation and schedules due waves once per hour.
     */
    fun update() {
        val currentMonth = MonthDay.now().month
        val due = mutableListOf<SeasonalEvent>()
        for (event in SeasonalEvent.entries) {
            if (event.month() != currentMonth) {
                activeEvents.setCount(event, 0)
                continue
            }

            val hours = activeEvents.add(event, 1)
            if (hours == 0) {
                if (!settings.lifetimeQuota()) SeasonalEventPersistence.resetPickups(event)
            } else if (hours >= settings.waveIntervalHours()) {
                due += event
                activeEvents.setCount(event, 1)
            }
        }

        if (due.isNotEmpty() && !waveRunning) scheduleWaves(due)
    }

    /**
     * Runs all due waves in small game-thread batches, including unsuccessful rolls and blocked tile attempts.
     */
    private fun scheduleWaves(events: List<SeasonalEvent>) {
        val taggedZones = HashMultiset.create<SubZone>()
        val maxTags = activeEvents.elementSet().size
        val steps = sequence<Unit> {
            for (event in events) dropItems(event, taggedZones, maxTags)
        }.iterator()

        waveRunning = true
        world.schedule(1.minutes) { task ->
            try {
                repeat(WAVE_STEPS_PER_BATCH) {
                    if (!steps.hasNext()) {
                        task.cancel()
                        waveRunning = false
                        return@schedule
                    }
                    steps.next()
                }
            } catch (failure: Exception) {
                task.cancel()
                waveRunning = false
                throw failure
            }
        }
    }

    /**
     * Rolls and places the event's items, stopping when its pickup quota has already been reached.
     */
    private suspend fun SequenceScope<Unit>.dropItems(
        event: SeasonalEvent,
        taggedZones: HashMultiset<SubZone>,
        maxTags: Int
    ) {
        if (SeasonalEventPersistence.getPickups(event) >= settings.quota()) return

        val drops = computeDropItems(event)
        if (drops.isEmpty()) return
        for (zone in SubZone.entries.shuffled()) {
            if (taggedZones.count(zone) >= maxTags) continue

            val tries = (zone.area.size() / 100).coerceIn(1, 25)
            repeat(tries) {
                val position = zone.area.randomPosition()
                if (!world.collisionManager.isBlocked(position, false)) {
                    Collections.swap(drops, rand().nextInt(drops.size), drops.lastIndex)
                    val next = drops.removeLast()
                    world.addItem(SeasonalEventGroundItem(next.id, next.amount, position, event))
                    taggedZones.add(zone)
                }

                yield(Unit)
                if (drops.isEmpty()) return
            }
        }
    }

    /**
     * Rolls up to the configured drop count. Consumables are included without contributing to that count.
     */
    private suspend fun SequenceScope<Unit>.computeDropItems(event: SeasonalEvent): ArrayList<Item> {
        var remaining = settings.dropsPerWave()
        var rolls = remaining
        val drops = ArrayList<Item>()
        while (remaining > 0 && rolls-- > 0) {
            for (item in event.table.roll(null, null)) {
                if (item.id !in event.consumables) remaining--
                drops += item
            }
            yield(Unit)
        }
        return drops
    }
}
