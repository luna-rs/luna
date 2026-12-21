package game.content.seasonalEvents

import api.predef.gameService
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.luna.util.GsonUtils
import org.apache.logging.log4j.LogManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.time.YearMonth
import java.time.ZonedDateTime
import java.util.EnumMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

/**
 * Tracks seasonal pickup counts and wave starts on the game thread and persists snapshots off-thread.
 *
 * @author lare96
 */
object SeasonalEventPersistence {

    private val LEGACY_DATA_PATH = Path.of("data", "game", "world", "seasonal_events.json")
    private val DATA_PATH = LEGACY_DATA_PATH.resolveSibling("seasonal_event_player_pickups.json")
    private val WAVES_PATH = LEGACY_DATA_PATH.resolveSibling("seasonal_event_waves.json")
    private val logger = LogManager.getLogger()
    private val pickups = EnumMap<SeasonalEvent, Int>(SeasonalEvent::class.java)
    private val lastWaveStarts = EnumMap<SeasonalEvent, Instant>(SeasonalEvent::class.java)
    private var saveRequested = false
    private var saveTask = CompletableFuture.completedFuture<Void>(null)

    @Volatile
    var loaded = false
        private set

    /**
     * Restores counts and wave start times before seasonal events start.
     */
    fun load() {
        if (!Files.notExists(WAVES_PATH)) lastWaveStarts.putAll(readWaveStarts(WAVES_PATH))
        if (!Files.notExists(DATA_PATH)) {
            pickups.putAll(readPickups(DATA_PATH))
        } else {
            // The legacy count combined human and bot claims. Start the human-only quota once, preserving the old
            // file for reference. Allow the current holiday to resume its waves immediately after the migration.
            writePickups(emptyMap())
            if (Files.exists(LEGACY_DATA_PATH)) {
                val month = ZonedDateTime.now().month
                lastWaveStarts.keys.removeIf { it.month() == month }
            }
        }
        loaded = true
    }

    /**
     * Accepts the object written by Luna and the earlier key-value list format.
     */
    internal fun readPickups(path: Path): Map<SeasonalEvent, Int> {
        val data = requireNotNull(GsonUtils.readAsType(path, JsonElement::class.java))
        val restored = EnumMap<SeasonalEvent, Int>(SeasonalEvent::class.java)
        fun restore(key: String, value: JsonElement) {
            require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
            val count = value.asString.toInt()
            require(count >= 0)
            restored[SeasonalEvent.valueOf(key)] = count
        }

        if (data.isJsonObject) {
            for ((key, value) in data.asJsonObject.entrySet()) restore(key, value)
        } else {
            for (entry in data.asJsonArray) {
                val pair = entry.asJsonObject
                restore(pair["key"].asString, pair["value"])
            }
        }
        return restored
    }

    internal fun readWaveStarts(path: Path): Map<SeasonalEvent, Instant> {
        val data = requireNotNull(GsonUtils.readAsType(path, JsonObject::class.java))
        return data.entrySet().associate { (key, value) -> SeasonalEvent.valueOf(key) to Instant.parse(value.asString) }
    }

    fun getLastWaveStart(event: SeasonalEvent): Instant? = lastWaveStarts[event]

    /**
     * Persists wave starts before placement. Any seasonal quota reset is saved first so it can be retried
     * safely if the server stops before the wave start is saved.
     */
    fun saveWaveStarts(events: List<SeasonalEvent>, now: ZonedDateTime, lifetimeQuota: Boolean): CompletableFuture<Void>? {
        if (!saveTask.isDone) return null

        val starts = EnumMap(lastWaveStarts)
        for (event in events) {
            val previous = starts.put(event, now.toInstant())
            if (!lifetimeQuota && previous != null && YearMonth.from(previous.atZone(now.zone)) != YearMonth.from(now)) {
                pickups[event] = 0
                saveRequested = true
            }
        }

        val pickupSnapshot = if (saveRequested || saveTask.isCompletedExceptionally) EnumMap(pickups) else null
        saveTask = gameService.submit(Runnable {
            if (pickupSnapshot != null) writePickups(pickupSnapshot)
            writeSnapshot(WAVES_PATH, starts.mapValues { it.value.toString() })
        })
        saveRequested = false
        return saveTask
    }

    /**
     * Records the wave starts in memory once their snapshot has been saved.
     */
    fun recordWaveStarts(events: List<SeasonalEvent>, start: Instant) {
        for (event in events) lastWaveStarts[event] = start
    }

    /**
     * Queues the latest counts when they change, or retries a previous failed write.
     */
    fun save() {
        if (!saveTask.isDone || (!saveRequested && !saveTask.isCompletedExceptionally)) return

        val snapshot = EnumMap(pickups)
        saveTask = gameService.submit(Runnable { writePickups(snapshot) })
        saveRequested = false
    }

    /**
     * Waits for an outstanding write and saves newer counts on the shutdown executor.
     */
    fun flush(executor: Executor) {
        if (!loaded || (!saveRequested && saveTask.isDone && !saveTask.isCompletedExceptionally)) return

        val previous = saveTask
        val snapshot = EnumMap(pickups)
        val changed = saveRequested
        executor.execute {
            val saved = previous.handle { _, failure -> failure == null }.join()
            if (changed || !saved) writePickups(snapshot)
        }
    }

    private fun writePickups(snapshot: Map<SeasonalEvent, Int>) = writeSnapshot(DATA_PATH, snapshot)

    private fun writeSnapshot(path: Path, snapshot: Map<SeasonalEvent, *>) {
        try {
            val temp = Files.createTempFile(path.parent, ".seasonal-events-", ".tmp")
            try {
                GsonUtils.writeJson(snapshot, temp)
                Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (failure: Exception) {
            logger.error("Could not save seasonal event data to {}.", path, failure)
            throw failure
        }
    }

    fun incrementPickups(event: SeasonalEvent) {
        pickups[event] = getPickups(event) + 1
        saveRequested = true
    }

    fun getPickups(event: SeasonalEvent): Int = pickups[event] ?: 0
}
