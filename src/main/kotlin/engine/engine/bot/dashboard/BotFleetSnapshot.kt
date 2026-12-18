package engine.bot.dashboard

import java.time.Instant

/**
 * Every bot that was online at one moment. Immutable, so any thread may read it.
 *
 * The counts hold only names that at least one bot has. A bot without an activity or script is in [bots] but not in
 * the matching counts.
 *
 * @property tick The world tick it was built on.
 * @property time When it was built.
 * @property bots One row for each bot, in world index order.
 * @property activities How many bots are in each activity.
 * @property zones How many bots are in each zone.
 * @property scripts How many bots are running each script.
 * @author cbartram
 */
data class BotFleetSnapshot(val tick: Long,
                            val time: Instant,
                            val bots: List<BotFleetRow>,
                            val activities: Map<String, Int>,
                            val zones: Map<String, Int>,
                            val scripts: Map<String, Int>) {
    companion object {

        /**
         * What is published before the first snapshot is built.
         */
        val EMPTY = BotFleetSnapshot(0L, Instant.EPOCH, emptyList(), emptyMap(), emptyMap(), emptyMap())
    }
}

/**
 * One online bot in a [BotFleetSnapshot].
 *
 * @property totalLevel The levels in all skills together, without boosts or drains.
 * @property personality The name of the personality template the bot was made from.
 * @property activity The name of the activity the bot chose, or `null` between activities.
 * @property script The simple class name of the script the bot is running, or of the class that declares it when the
 * script is anonymous. `null` when the bot has none.
 * @property zone The zone of [subZone], or the zone the bot stands in when its script names none. `null` outside every
 * zone.
 * @property subZone The place the current script works in, or `null` when the script has none or is not there yet.
 * @property automation Whether this is a connected developer account running a script, rather than a server bot.
 * @author cbartram
 */
data class BotFleetRow(val username: String,
                       val combatLevel: Int,
                       val totalLevel: Int,
                       val personality: String,
                       val activity: String?,
                       val script: String?,
                       val zone: String?,
                       val subZone: String?,
                       val x: Int,
                       val y: Int,
                       val plane: Int,
                       val automation: Boolean)
