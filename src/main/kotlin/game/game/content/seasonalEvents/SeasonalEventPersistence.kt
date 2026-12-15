package game.content.seasonalEvents

import api.predef.gameService
import com.google.gson.JsonElement
import io.luna.util.GsonUtils
import org.apache.logging.log4j.LogManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.EnumMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

/**
 * Tracks seasonal pickup counts on the game thread and persists snapshots off-thread.
 *
 * @author lare96
 */
object SeasonalEventPersistence {

    private val DATA_PATH = Path.of("data", "game", "world", "seasonal_events.json")
    private val logger = LogManager.getLogger()
    private val pickups = EnumMap<SeasonalEvent, Int>(SeasonalEvent::class.java)
    private var saveRequested = false
    private var saveTask = CompletableFuture.completedFuture<Void>(null)

    @Volatile
    var loaded = false
        private set

    /**
     * Restores counts before seasonal events start.
     */
    fun load() {
        if (!Files.notExists(DATA_PATH)) pickups.putAll(readPickups(DATA_PATH))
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

    /**
     * Queues the latest counts when they change, or retries a previous failed write.
     */
    fun save() {
        if (!saveTask.isDone || (!saveRequested && !saveTask.isCompletedExceptionally)) return

        val snapshot = EnumMap(pickups)
        saveTask = gameService.submit(Runnable { writeSnapshot(snapshot) })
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
            if (changed || !saved) writeSnapshot(snapshot)
        }
    }

    private fun writeSnapshot(snapshot: Map<SeasonalEvent, Int>) {
        try {
            val temp = Files.createTempFile(DATA_PATH.parent, ".seasonal-events-", ".tmp")
            try {
                GsonUtils.writeJson(snapshot, temp)
                Files.move(temp, DATA_PATH, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (failure: Exception) {
            logger.error("Could not save seasonal event pickup counts.", failure)
            throw failure
        }
    }

    fun resetPickups(event: SeasonalEvent) {
        pickups[event] = 0
        saveRequested = true
    }

    fun incrementPickups(event: SeasonalEvent) {
        pickups[event] = getPickups(event) + 1
        saveRequested = true
    }

    fun getPickups(event: SeasonalEvent): Int = pickups[event] ?: 0
}
