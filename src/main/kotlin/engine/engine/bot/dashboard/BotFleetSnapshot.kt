package engine.bot.dashboard

import java.time.Instant

/**
 * Every bot that was online at one moment, and how the server was doing. Immutable, so any thread may read it.
 *
 * The dashboard sends it to the browser as JSON with the property names below. [time] is in epoch milliseconds, and a
 * property that is `null` is left out:
 * ```
 * {"tick": 1042, "time": 1797612479645,
 *  "server": {"onlineSince": 1797609860000, "players": 2, "bots": 487, "botTarget": 500, "botAccounts": 1349,
 *             "botExperience": 13.0, "playerExperience": 5.0,
 *             "load": {"time": 1797612470000, "seconds": 15, "cores": 4, "container": true, "memoryLimit": 6144,
 *                      "heap": 3012, "heapLimit": 4608, "cpu": [0.52, 0.49], "memory": [5021, 5048],
 *                      "tick": [50, 51], "slowestTick": [74, 81]}},
 *  "bots": [{"username": "brad_nomad", "combatLevel": 3, "totalLevel": 30, "personality": "NO_LIFE",
 *            "activity": "TRAINING_SKILLS", "script": "MineBotScript", "zone": "VARROCK", "subZone": "VARROCK_SW_MINE",
 *            "position": {"x": 3182, "y": 3376, "plane": 0}, "automation": false}],
 *  "activities": {"TRAINING_SKILLS": 1}, "zones": {"VARROCK": 1}, "scripts": {"MineBotScript": 1},
 *  "news": [{"number": 1797612000417, "time": 1797612470200, "kind": "LEVEL", "bot": "brad_nomad", "skill": "Mining",
 *            "level": 15, "gained": 1}],
 *  "bosses": [{"name": "Giant Mole", "kills": 14, "bots": 2, "best": [{"bot": "brad_nomad", "kills": 9},
 *                                                                     {"bot": "zoe_kid", "kills": 5}]}]}
 * ```
 *
 * The counts hold only names that at least one bot has. A bot without an activity or script is in [bots] but not in
 * the matching counts.
 *
 * @property tick The world tick it was built on.
 * @property time When it was built.
 * @property server The server and its world as a whole.
 * @property bots One row for each bot, in world index order.
 * @property activities How many bots are in each activity.
 * @property zones How many bots are in each zone.
 * @property scripts How many bots are running each script.
 * @property news What happened to bots lately, with the oldest first. Each snapshot repeats what is still recent, so a
 * reader who missed one misses nothing, and leaves out the numbers it has seen.
 * @property bosses The bosses that bots have killed, those of offline bots included, with the most killed first.
 * @author cbartram
 */
data class BotFleetSnapshot(val tick: Long,
                            val time: Instant,
                            val server: ServerSnapshot,
                            val bots: List<BotFleetRow>,
                            val activities: Map<String, Int>,
                            val zones: Map<String, Int>,
                            val scripts: Map<String, Int>,
                            val news: List<BotNewsEntry>,
                            val bosses: List<BossStanding>)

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
 * @property position The tile the bot stands on.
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
                       val position: DashboardPosition,
                       val automation: Boolean)

/**
 * A tile in the world, as the dashboard sends it.
 *
 * @author cbartram
 */
data class DashboardPosition(val x: Int, val y: Int, val plane: Int)
