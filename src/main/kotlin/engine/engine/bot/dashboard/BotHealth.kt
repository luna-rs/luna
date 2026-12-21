package engine.bot.dashboard

import api.bot.zone.Zone
import com.google.common.collect.ImmutableList
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.BotLogManager
import io.luna.game.model.mob.bot.BotLogManager.BotLogEntry
import java.time.Duration
import java.time.Instant
import java.util.TreeMap

/**
 * How one bot was at one moment, for [BotHealth].
 *
 * @property script The name of the script it runs, or `null` for none.
 * @property progress Changes when the bot gains experience or items, or loses items.
 * @property log The log of the bot, which is another one after each login.
 * @author cbartram
 */
internal class BotLook(val username: String,
                       val activity: String?,
                       val script: String?,
                       val position: Position,
                       val progress: Long,
                       val log: BotLogManager)

/**
 * Notices what goes wrong with the bots: those that stand still, scripts that start over and over, trips that fail and
 * the lines of the decision logs that tell about trouble.
 *
 * It follows from [look] to [look] what each bot does and logs. A bot keeps its last 100 lines, so it has to be looked at
 * every few seconds. Counts are kept for a day and begin again with a restart. Safe to call from any thread.
 *
 * @param since When it began to look.
 * @author cbartram
 */
internal class BotHealth(private val since: Instant) {

    companion object {

        /**
         * How long a bot has to stand still to be named.
         */
        val STILL: Duration = Duration.ofMinutes(5)

        /**
         * How often a script has to start within [LOOP] to be named.
         */
        const val MANY_STARTS = 10

        val LOOP: Duration = Duration.ofMinutes(10)

        /**
         * The most entries in each list of a snapshot.
         */
        const val MOST = 50

        /**
         * The activities in which a bot waits for others at one place.
         */
        val WAITING = setOf("MERCHANTING", "SOCIALIZING")

        /**
         * What a line about trouble says. The page of a bot sorts its log by the same pattern, in `steps.js`.
         */
        val TROUBLE = Regex("""\bfail(s|ed|ure)?\b|\bdid(n't| not)\b|\bcan(no|')t\b|\bcould(n't| not)\b|\b(don't|doesn't) have\b|no longer (have|available)|\bunavailable\b|\bnot (available|found|enough)\b|\bunreachable\b|timed out|took too long|stopped making progress|\bno space\b|isn't open\b|giving up|\bstuck\b|\bis missing\b|aborted because|exhausted attempts|stopping script""",
            RegexOption.IGNORE_CASE)

        /**
         * The lines that sound like trouble and are none, as in `steps.js`.
         */
        val NO_TROUBLE = Regex("""^(Banking request aborted|Cleared targeting cache|Shuffled |Rejected |Skipping candidate zone)""")

        private val SCRIPT = Regex("""^(Running|Pausing|Terminating) script \{(.+)}\.$""")

        private val FAILED_TRIP = Regex("""^WebWalk: all \d+ attempts to \((\d+),(\d+),(\d+)\) failed\. (.*)$""")
    }

    /**
     * What is known about one bot from the looks before.
     */
    private class Followed(val log: BotLogManager) {
        var tile: Position? = null
        var progress = 0L
        var movedAt: Instant = Instant.EPOCH
        var lastLine = 0L

        /**
         * The script that the lines are about.
         */
        var script: String? = null

        /**
         * The scripts that were interrupted, whose next start only carries on.
         */
        val paused = HashSet<String>()

        /**
         * When each script started in the last [LOOP].
         */
        val starts = HashMap<String, ArrayDeque<Instant>>()
        var look: BotLook? = null
    }

    private val bots = HashMap<String, Followed>()

    private val troubles = Tally<Trouble>()

    private val failedTrips = Tally<FailedTrip>()

    private val restarts = Tally<Unit>()

    /**
     * How many seconds bots spent in each script.
     */
    private val scriptSeconds = Tally<Unit>()

    private var lastLook: Instant? = null

    private var missedLines = 0L

    private class Trouble(val bot: String, val text: String)

    private class FailedTrip(val place: Position, val bot: String, val text: String)

    /**
     * Takes in how every online bot is now. Bots that are left out have logged out.
     */
    @Synchronized
    fun look(looks: List<BotLook>, now: Instant) {
        val seconds = lastLook?.let { Duration.between(it, now).toSeconds().coerceIn(0, 60) } ?: 0
        lastLook = now
        val online = looks.mapTo(HashSet()) { it.username }
        bots.keys.retainAll(online)
        for (look in looks) {
            val bot = bots[look.username]?.takeIf { it.log === look.log }
                ?: Followed(look.log).also { bots[look.username] = it }
            if (bot.tile != look.position || bot.progress != look.progress) {
                bot.tile = look.position
                bot.progress = look.progress
                bot.movedAt = now
            }
            bot.look = look
            if (look.script != null) scriptSeconds.add(look.script, seconds.toInt(), now)
            bot.script = bot.script ?: look.script
            read(look.username, bot, look.log.recentEntries())
            bot.starts.values.forEach { starts ->
                while (starts.isNotEmpty() && starts.first() < now - LOOP) starts.removeFirst()
            }
            bot.starts.values.removeIf { it.isEmpty() }
        }
        listOf(troubles, failedTrips, restarts, scriptSeconds).forEach { it.prune(now) }
    }

    private fun read(username: String, bot: Followed, lines: List<BotLogEntry>) {
        val new = lines.filter { it.id > bot.lastLine }
        if (new.isEmpty()) return
        missedLines += new.first().id - bot.lastLine - 1
        bot.lastLine = new.last().id
        for (line in new) {
            val script = SCRIPT.find(line.text)
            if (script != null) {
                follow(bot, script.groupValues[1], scriptName(script.groupValues[2]), line.timestamp)
                continue
            }
            FAILED_TRIP.find(line.text)?.let { trip ->
                val (x, y, plane, text) = trip.destructured
                val place = Position(x.toInt(), y.toInt(), plane.toInt())
                failedTrips.add(place.regionId.toString(), 1, line.timestamp, FailedTrip(place, username, text))
            }
            if (TROUBLE.containsMatchIn(line.text) && !NO_TROUBLE.containsMatchIn(line.text)) {
                troubles.add(bot.script ?: "None", 1, line.timestamp, Trouble(username, line.text))
            }
        }
    }

    private fun follow(bot: Followed, what: String, script: String, time: Instant) {
        when (what) {
            "Running" -> {
                bot.script = script
                if (!bot.paused.remove(script)) {
                    bot.starts.getOrPut(script) { ArrayDeque() } += time
                    restarts.add(script, 1, time)
                }
            }
            "Pausing" -> bot.paused += script
            else -> bot.paused -= script
        }
    }

    @Synchronized
    fun snapshot(now: Instant): HealthSnapshot {
        val standing = bots.mapNotNull { (username, bot) ->
            val look = bot.look ?: return@mapNotNull null
            if (Duration.between(bot.movedAt, now) < STILL) return@mapNotNull null
            val (x, y, plane) = look.position.let { Triple(it.x, it.y, it.z) }
            StandingBot(username, look.activity, look.script, Zone.of(look.position)?.name,
                DashboardPosition(x, y, plane), bot.movedAt, look.activity in WAITING)
        }.sortedWith(compareBy({ it.waiting }, { it.since }))
        val loops = bots.flatMap { (username, bot) ->
            bot.starts.filterValues { it.size >= MANY_STARTS }
                .map { (script, starts) -> LoopingScript(username, script, starts.size) }
        }.sortedWith(compareByDescending<LoopingScript> { it.starts }.thenBy { it.bot })
        return HealthSnapshot(now, since, bots.size, missedLines,
            standing = ImmutableList.copyOf(standing.take(MOST)),
            standingInAll = standing.count { !it.waiting },
            waitingInAll = standing.count { it.waiting },
            loops = ImmutableList.copyOf(loops.take(MOST)),
            trips = ImmutableList.copyOf(failedTrips.counts(now).take(MOST).map { (_, count, last) ->
                val (place, bot, text) = last!!.let { Triple(it.place, it.bot, it.text) }
                FailedTripSnapshot(Zone.of(place)?.name, DashboardPosition(place.x, place.y, place.z), count.day,
                    count.hour, bot, text)
            }),
            scripts = ImmutableList.copyOf(troubles.counts(now).take(MOST).map { (script, count, last) ->
                ScriptTroubleSnapshot(script, count.day, count.hour, restarts.day(script),
                    rounded(scriptSeconds.day(script) / 3600.0), last!!.bot, last.text)
            }))
    }
}

/**
 * Counts things by name over the last day, with the last example of each. The oldest hour goes in steps of ten minutes.
 */
internal class Tally<T> {

    companion object {
        private const val STEP_MILLIS = 600_000L

        private const val HOUR_STEPS = 6

        private const val DAY_STEPS = 144
    }

    class Count(val day: Int, val hour: Int)

    /**
     * The counts by name, for each step of ten minutes.
     */
    private val steps = TreeMap<Long, HashMap<String, Int>>()

    private val examples = HashMap<String, T>()

    fun add(name: String, count: Int, time: Instant, example: T? = null) {
        steps.getOrPut(stepOf(time)) { HashMap() }.merge(name, count, Int::plus)
        if (example != null) examples[name] = example
    }

    fun prune(now: Instant) {
        if (steps.isEmpty() || steps.firstKey() > stepOf(now) - DAY_STEPS) return
        steps.headMap(stepOf(now) - DAY_STEPS, true).clear()
        examples.keys.retainAll(steps.values.flatMapTo(HashSet()) { it.keys })
    }

    fun day(name: String): Int = steps.values.sumOf { it[name] ?: 0 }

    /**
     * Every name with its count and last example, starting with the highest count.
     */
    fun counts(now: Instant): List<Triple<String, Count, T?>> {
        val lastHour = steps.tailMap(stepOf(now) - HOUR_STEPS, false).values
        return steps.values.flatMapTo(HashSet()) { it.keys }.map { name ->
            Triple(name, Count(day(name), lastHour.sumOf { it[name] ?: 0 }), examples[name])
        }.sortedWith(compareByDescending<Triple<String, Count, T?>> { it.second.day }.thenBy { it.first })
    }

    private fun stepOf(time: Instant) = Math.floorDiv(time.toEpochMilli(), STEP_MILLIS)
}

/**
 * What goes wrong with the bots. Counts are for the last day, or since the server started if that is later. Immutable,
 * so any thread may read it.
 *
 * As JSON, where times are in epoch milliseconds and a property that is `null` is left out:
 * ```
 * {"time": 1797612479645, "since": 1797609860000, "bots": 487, "missedLines": 0,
 *  "standing": [{"bot": "brad_nomad", "activity": "TRAINING_SKILLS", "script": "MineBotScript", "zone": "VARROCK",
 *                "position": {"x": 3182, "y": 3376, "plane": 0}, "since": 1797611879645, "waiting": false}],
 *  "standingInAll": 1, "waitingInAll": 0,
 *  "loops": [{"bot": "zoe_kid", "script": "SmeltBotScript", "starts": 14}],
 *  "trips": [{"zone": "VARROCK", "position": {"x": 3182, "y": 3436, "plane": 0}, "day": 12, "hour": 3,
 *             "bot": "zoe_kid", "text": "No route."}],
 *  "scripts": [{"script": "MineBotScript", "day": 40, "hour": 4, "starts": 210, "hours": 96.5, "bot": "zoe_kid",
 *               "text": "WebWalk: attempt 1 of 3 failed, planning again. No route."}]}
 * ```
 *
 * @property since When the counts began.
 * @property bots How many bots are online.
 * @property missedLines How many lines of decision logs were gone before they could be read.
 * @property standing The bots that have neither moved nor gained or lost anything for a while. Those that wait for others
 * come last, then those that stand for the longest time come first.
 * @property standingInAll How many bots stand still and do not wait for others.
 * @property waitingInAll How many bots stand still because their activity is to wait for others.
 * @property loops The scripts that start over and over.
 * @property trips Where trips went that failed for good, by region.
 * @property scripts The trouble that bots logged, by the script they ran.
 * @author cbartram
 */
data class HealthSnapshot(val time: Instant,
                          val since: Instant,
                          val bots: Int,
                          val missedLines: Long,
                          val standing: List<StandingBot>,
                          val standingInAll: Int,
                          val waitingInAll: Int,
                          val loops: List<LoopingScript>,
                          val trips: List<FailedTripSnapshot>,
                          val scripts: List<ScriptTroubleSnapshot>)

/**
 * A bot that stands still.
 *
 * @property since When it last moved, gained experience, or gained or lost an item.
 * @property waiting Whether its activity is one in which bots wait for others.
 * @author cbartram
 */
data class StandingBot(val bot: String,
                       val activity: String?,
                       val script: String?,
                       val zone: String?,
                       val position: DashboardPosition,
                       val since: Instant,
                       val waiting: Boolean)

/**
 * A script that one bot started many times.
 *
 * @property starts How often it started in the last ten minutes. Carrying on after an interruption is no start.
 * @author cbartram
 */
data class LoopingScript(val bot: String, val script: String, val starts: Int)

/**
 * A region that trips failed to reach.
 *
 * @property zone The zone that the last destination is in, or `null` outside of every zone.
 * @property position The last destination.
 * @property day How many trips there failed in the last day.
 * @property hour How many of them in about the last hour.
 * @property bot Who made the last one.
 * @property text Why the last one failed.
 * @author cbartram
 */
data class FailedTripSnapshot(val zone: String?,
                              val position: DashboardPosition,
                              val day: Int,
                              val hour: Int,
                              val bot: String,
                              val text: String)

/**
 * The trouble that bots logged while they ran a script.
 *
 * @property day How many lines about trouble there were in the last day.
 * @property hour How many of them in about the last hour.
 * @property starts How often the script started in the last day.
 * @property hours How many hours all bots together ran it in the last day.
 * @property bot Who logged the last line.
 * @property text The last line.
 * @author cbartram
 */
data class ScriptTroubleSnapshot(val script: String,
                                 val day: Int,
                                 val hour: Int,
                                 val starts: Int,
                                 val hours: Double,
                                 val bot: String,
                                 val text: String)
