package game.content.seasonalEvents

import api.bot.zone.SubZone
import api.predef.ext.schedule
import api.predef.rand
import api.predef.world
import com.google.common.collect.HashMultiset
import io.luna.Luna
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import org.apache.logging.log4j.LogManager
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.CompletableFuture
import kotlin.time.Duration.Companion.minutes

/**
 * Schedules seasonal events and distributes their items across the world.
 * Each active event keeps its own persistent wave start time and pickup quota.
 *
 * @author lare96
 */
object SeasonalEventScheduler {

    /**
     * The maximum number of table rolls and world placement attempts combined in each minute of a wave.
     */
    private const val WAVE_STEPS_PER_BATCH = 8
    private const val NEARBY_RARE_WAVE_ODDS = 10

    private val logger = LogManager.getLogger()
    private val settings = Luna.settings().events()
    private var waveRunning = false

    /**
     * Schedules one wave per due event, using elapsed time since its last saved start.
     */
    fun update() {
        if (waveRunning) return

        val now = ZonedDateTime.now()
        val active = SeasonalEvent.entries.filter { it.month() == now.month }
        val due = active.filter { event ->
            isWaveDue(SeasonalEventPersistence.getLastWaveStart(event), now.toInstant(), settings.waveIntervalHours())
        }
        if (due.isEmpty() || !SeasonalDropPlacement.hasEligiblePlayer(world)) return

        val saved = SeasonalEventPersistence.saveWaveStarts(due, now, settings.lifetimeQuota()) ?: return
        scheduleWaves(due, active.size, now, saved)
    }

    internal fun isWaveDue(lastStart: Instant?, now: Instant, intervalHours: Int): Boolean =
        lastStart == null || !now.isBefore(lastStart.plus(intervalHours.coerceAtLeast(1).toLong(), ChronoUnit.HOURS))

    /**
     * Runs all due waves in small game-thread batches, including unsuccessful rolls and blocked tile attempts.
     */
    private fun scheduleWaves(events: List<SeasonalEvent>, maxTags: Int, start: ZonedDateTime, saved: CompletableFuture<Void>) {
        val taggedZones = HashMultiset.create<SubZone>()
        val steps = sequence<Unit> {
            if (saved.isCompletedExceptionally) return@sequence
            SeasonalEventPersistence.recordWaveStarts(events, start.toInstant())
            for (event in events) {
                if (event.month() == ZonedDateTime.now().month) dropItems(event, start.year, taggedZones, maxTags)
            }
        }.iterator()

        waveRunning = true
        world.schedule(1.minutes) { task ->
            if (!saved.isDone) return@schedule
            try {
                if (!saved.isCompletedExceptionally && !SeasonalDropPlacement.hasEligiblePlayer(world)) {
                    // The saved start still applies if the last eligible player left before placement.
                    SeasonalEventPersistence.recordWaveStarts(events, start.toInstant())
                    task.cancel()
                    waveRunning = false
                    return@schedule
                }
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
     * Rolls the event's items and checks quota for each rare placed.
     */
    private suspend fun SequenceScope<Unit>.dropItems(
        event: SeasonalEvent,
        seasonYear: Int,
        taggedZones: HashMultiset<SubZone>,
        maxTags: Int
    ) {
        if (SeasonalEventPersistence.getPickups(event) >= settings.quota()) {
            logger.info("{} seasonal wave skipped because the pickup quota has been reached.", event.title)
            return
        }

        val targets = SeasonalDropPlacement.targets(world.players, event, seasonYear)
        val drops = computeDropItems(event)
        var placeRareNearby = rand().nextInt(NEARBY_RARE_WAVE_ODDS) == 0
        val rolled = drops.size
        var placed = 0
        var queued = 0
        var placedNearPlayers = 0
        val collision = world.collisionManager
        zones@ for (zone in SubZone.entries.shuffled()) {
            if (drops.isEmpty()) break
            if (taggedZones.count(zone) >= maxTags) continue

            val tries = (zone.area.size() / 100).coerceIn(1, 25)
            for (attempt in 0 until tries) {
                val randomPosition = zone.area.randomPosition()
                if (!collision.isBlocked(randomPosition, false)) {
                    Collections.swap(drops, rand().nextInt(drops.size), drops.lastIndex)
                    val next = drops.removeLast()
                    val nearby = when {
                        next.id in event.consumables ->
                            SeasonalDropPlacement.nearbyPosition(targets, event, seasonYear, collision)
                        placeRareNearby -> {
                            placeRareNearby = false
                            SeasonalDropPlacement.rareNearbyPosition(world.players, event, seasonYear, collision)
                        }
                        else -> null
                    }
                    val drop = SeasonalEventGroundItem(next.id, next.amount, nearby ?: randomPosition, event, seasonYear)
                    if (drop.spawn()) {
                        if (drop.state == EntityState.ACTIVE) {
                            placed++
                            if (nearby != null) placedNearPlayers++
                        } else {
                            queued++
                        }
                        if (nearby == null) taggedZones.add(zone)
                    }
                }

                yield(Unit)
                if (drops.isEmpty()) break@zones
            }
        }
        logger.info("{} seasonal wave placed {} of {} rolled drops ({} queued, {} placed near players).",
                    event.title, placed, rolled, queued, placedNearPlayers)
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
