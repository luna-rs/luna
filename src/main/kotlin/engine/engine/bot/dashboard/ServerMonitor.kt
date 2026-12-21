package engine.bot.dashboard

import com.google.common.base.Ticker
import com.google.common.collect.EvictingQueue
import io.luna.Luna
import io.luna.game.TickTimes
import io.luna.game.model.World
import org.apache.logging.log4j.LogManager
import java.time.Clock
import java.time.Duration
import kotlin.math.roundToInt

/**
 * Follows how busy the server is, and describes the server as a whole for the bot dashboard.
 *
 * Make it when the server begins to accept logins, and call [sample] every [SAMPLE_SECONDS] seconds from then on. It
 * remembers the last [HISTORY], also while nobody looks at the dashboard.
 *
 * @param world The world to describe.
 * @param ticks How long the ticks of [world] take. Nobody else may take them.
 * @param clock Tells the time of day.
 * @param ticker Measures the time between two samples.
 * @param resources What the server uses.
 * @author cbartram
 */
class ServerMonitor @JvmOverloads constructor(private val world: World,
                                              private val ticks: TickTimes,
                                              private val clock: Clock = Clock.systemUTC(),
                                              private val ticker: Ticker = Ticker.systemTicker(),
                                              private val resources: ServerResources = ServerResources()) {

    companion object {
        private val logger = LogManager.getLogger(ServerMonitor::class.java)

        /**
         * How many seconds pass between two samples.
         */
        const val SAMPLE_SECONDS = 15L

        /**
         * How far back the samples go.
         */
        private val HISTORY = Duration.ofHours(1)

        private const val MEBIBYTE = 1024.0 * 1024.0

        private const val MILLISECOND = 1_000_000.0
    }

    /**
     * What was measured at one time, as in the lists of [ServerLoad].
     */
    private class Sample(val cpu: Double, val memory: Int, val tick: Int?, val slowestTick: Int?)

    private val onlineSince = clock.instant()

    /**
     * The last samples. Only [sample] uses them.
     */
    private val samples = EvictingQueue.create<Sample>((HISTORY.toSeconds() / SAMPLE_SECONDS).toInt())

    /**
     * The time and the processor time of the last sample, or of the start before the first.
     */
    private var measuredAt = ticker.read()

    private var cpuNanos = resources.cpuNanos()

    /**
     * Whether a sample has failed, so that it is logged once.
     */
    private var failed = false

    @Volatile
    private var load = load(resources.container())

    init {
        // The ticks before now are those of the start.
        ticks.take()
    }

    /**
     * Describes the server as it is now, with the last sample of its load. Safe to call from any thread.
     */
    fun snapshot(): ServerSnapshot = ServerSnapshot(
        onlineSince = onlineSince,
        players = world.playerMap.values.count { !it.isBot },
        bots = world.bots.onlineCount,
        botTarget = world.botManager.scheduleService.populationTarget,
        botAccounts = world.bots.savedNames.size,
        botExperience = Luna.settings().bots().experienceMultiplier(),
        playerExperience = Luna.settings().game().experienceMultiplier(),
        load = load)

    /**
     * Measures what the server used since the last call. Never throws, so that a timer goes on calling it. One thread
     * at a time.
     */
    fun sample() {
        try {
            measure()
        } catch (e: Throwable) {
            if (!failed) {
                failed = true
                logger.warn("The bot dashboard could not measure the server's load.", e)
            }
        }
    }

    private fun measure() {
        val now = ticker.read()
        val cpuNow = resources.cpuNanos()
        val cpu = (cpuNow - cpuNanos).toDouble() / (now - measuredAt)
        measuredAt = now
        cpuNanos = cpuNow
        val container = resources.container()
        val finished = ticks.take()
        val ticked = finished.count > 0
        samples += Sample(
            cpu = (cpu * 100).roundToInt() / 100.0,
            memory = mebibytes((container ?: resources.heap()).used),
            tick = if (ticked) (finished.average / MILLISECOND).roundToInt() else null,
            slowestTick = if (ticked) (finished.max / MILLISECOND).roundToInt() else null)
        load = load(container)
    }

    /**
     * Puts the samples together with the limits of now.
     */
    private fun load(container: MemoryUse?): ServerLoad {
        val heap = resources.heap()
        return ServerLoad(
            time = if (samples.isEmpty()) null else clock.instant(),
            seconds = SAMPLE_SECONDS.toInt(),
            cores = resources.cores,
            container = container != null,
            memoryLimit = mebibytes((container ?: heap).limit),
            heap = mebibytes(heap.used),
            heapLimit = mebibytes(heap.limit),
            cpu = samples.map { it.cpu },
            memory = samples.map { it.memory },
            tick = samples.map { it.tick },
            slowestTick = samples.map { it.slowestTick })
    }

    private fun mebibytes(bytes: Long): Int = (bytes / MEBIBYTE).roundToInt()
}
