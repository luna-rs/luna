package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * How the bots have fared in the last days, one [HistorySample] a minute. It outlives a restart. Safe to call from any
 * thread, but every call can wait for the disk, so never call it from the game thread.
 *
 * @param folder The folder for the files.
 * @author cbartram
 */
internal class WorldHistory(folder: Path) {

    private val files = DayFiles(folder, "world", HistorySample::class.java)

    private val samples = ArrayDeque<HistorySample>()

    /**
     * Reads what earlier runs of the server wrote. Call it once, before anything else.
     */
    @Synchronized
    fun load(now: Instant) {
        samples += files.read(now.toEpochMilli())
        prune(now.toEpochMilli())
    }

    @Synchronized
    fun add(sample: HistorySample) {
        files.add(sample.time, sample)
        samples += sample
        prune(sample.time)
    }

    private fun prune(now: Long) {
        val oldest = now - Duration.ofDays(DayFiles.KEPT_DAYS).toMillis()
        while (samples.isNotEmpty() && samples.first().time < oldest) samples.removeFirst()
    }

    /**
     * Sums up the time until [now] in equal steps.
     */
    @Synchronized
    fun snapshot(span: HistorySpan, now: Instant): HistorySnapshot {
        val millis = span.step.toMillis()
        // Steps start at round times, so that they do not change from one answer to the next.
        val end = Math.floorDiv(now.toEpochMilli(), millis) * millis + millis
        val start = end - span.steps * millis
        val shown = samples.filter { it.time in start until end }
        val steps = shown.groupBy { Math.floorDiv(it.time - start, millis).toInt() }.toSortedMap()
        return HistorySnapshot(now, Instant.ofEpochMilli(start), span.step.toSeconds().toInt(), span.steps,
            ImmutableList.copyOf(shown.map { it.started }.distinct().filter { it >= start }
                .map { Instant.ofEpochMilli(it) }),
            ImmutableList.copyOf(steps.map { (step, samples) -> sumUp(step, samples) }))
    }

    private fun sumUp(step: Int, samples: List<HistorySample>): HistoryStep {
        val activities = HashMap<String, Int>()
        samples.forEach { sample -> sample.activities.forEach { (name, bots) -> activities.merge(name, bots, Int::plus) } }
        val seconds = maxOf(1, samples.sumOf { it.seconds })
        return HistoryStep(step, seconds,
            bots = average(samples.sumOf { it.bots }, samples),
            target = samples.last().target,
            players = samples.maxOf { it.players },
            activities = ImmutableMap.copyOf(activities.mapValues { average(it.value, samples) }),
            hourlyExperience = samples.sumOf { it.experience } * 3600 / seconds,
            deaths = samples.sumOf { it.deaths },
            kills = samples.sumOf { it.kills },
            bosses = samples.sumOf { it.bosses },
            ties = samples.last().ties,
            grudges = samples.last().grudges,
            friendships = samples.last().friendships)
    }

    private fun average(sum: Int, samples: List<HistorySample>): Double =
        (10.0 * sum / samples.size).roundToInt() / 10.0
}

/**
 * How far back a [HistorySnapshot] goes.
 *
 * @author cbartram
 */
internal enum class HistorySpan(val hours: Int, val step: Duration) {
    DAY(24, Duration.ofMinutes(5)),
    WEEK(168, Duration.ofMinutes(30));

    val steps = Duration.ofHours(hours.toLong()).dividedBy(step).toInt()

    companion object {
        /**
         * The span of as many hours, or a day if there is none.
         */
        fun of(hours: String?): HistorySpan = entries.find { it.hours.toString() == hours } ?: DAY
    }
}

/**
 * How the bots did in about a minute, as it is written to the disk.
 *
 * @property time When it was taken, in epoch milliseconds.
 * @property started When the server began to accept logins, in epoch milliseconds.
 * @property seconds How long it is since the one before.
 * @property bots How many server bots were online.
 * @property target How many bots the scheduler wanted online, or 0 for none.
 * @property players How many real players were online.
 * @property activities How many bots were in each activity.
 * @property experience How much experience bots gained in all skills together.
 * @property deaths How often a bot died.
 * @property kills How often a bot killed a player or another bot.
 * @property bosses How often a bot killed a boss.
 * @property ties How many feelings all bots had about somebody, or 0 if that was not counted.
 * @property grudges How many of the [ties] were grudges.
 * @property friendships How many pairs of bots were friends.
 * @author cbartram
 */
internal class HistorySample(val time: Long,
                             val started: Long,
                             val seconds: Int,
                             val bots: Int,
                             val target: Int,
                             val players: Int,
                             val activities: Map<String, Int>,
                             val experience: Long,
                             val deaths: Int,
                             val kills: Int,
                             val bosses: Int,
                             val ties: Int = 0,
                             val grudges: Int = 0,
                             val friendships: Int = 0)

/**
 * How the bots fared in the last day or week. Immutable, so any thread may read it.
 *
 * As JSON, with times in epoch milliseconds:
 * ```
 * {"time": 1797612479645, "from": 1797526200000, "seconds": 300, "places": 288, "starts": [1797609860000],
 *  "steps": [{"step": 278, "seconds": 300, "bots": 487.0, "target": 500, "players": 2, "activities": {"PKING": 31.5},
 *             "hourlyExperience": 5400000, "deaths": 12, "kills": 3, "bosses": 0,
 *             "ties": 1807, "grudges": 1397, "friendships": 0}]}
 * ```
 *
 * @property from When the first step begins.
 * @property seconds How long a step is.
 * @property places How many steps there are, also those that nothing is known of.
 * @property starts When the server began to accept logins, for each start in this time. A deploy is one of them.
 * @property steps The steps that something is known of, with the oldest first.
 * @author cbartram
 */
data class HistorySnapshot(val time: Instant,
                           val from: Instant,
                           val seconds: Int,
                           val places: Int,
                           val starts: List<Instant>,
                           val steps: List<HistoryStep>)

/**
 * One step of a [HistorySnapshot].
 *
 * @property step Its number, from 0.
 * @property seconds How much of it was measured. That is less for the last step, and around a start of the server.
 * @property bots How many bots were online on average.
 * @property target How many the scheduler wanted at the end of it.
 * @property players The most real players that were online at once.
 * @property activities How many bots were in each activity on average.
 * @property hourlyExperience How much experience all bots together gained in an hour, at the speed of this step.
 * @property ties How many feelings all bots had about somebody at the end of it, or 0 if that is not known.
 * @author cbartram
 */
data class HistoryStep(val step: Int,
                       val seconds: Int,
                       val bots: Double,
                       val target: Int,
                       val players: Int,
                       val activities: Map<String, Double>,
                       val hourlyExperience: Long,
                       val deaths: Int,
                       val kills: Int,
                       val bosses: Int,
                       val ties: Int,
                       val grudges: Int,
                       val friendships: Int)
