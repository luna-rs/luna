package engine.bot.dashboard

import api.bot.script.ZonedBotScript
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.task.Task
import org.apache.logging.log4j.LogManager
import java.time.Clock
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer
import java.util.function.Supplier
import kotlin.math.roundToLong

/**
 * Builds the bot dashboard's snapshots on the game thread and publishes them to every other thread.
 *
 * Bot state is only safe to read on the game thread, so other threads [watch] the snapshots or ask for the [current]
 * one, and never touch a [Bot]. Nothing is built while nobody does either. The same goes for everything about one bot,
 * which is only built for whoever watches that bot or asks for its [detail].
 *
 * @param world The world whose bots are shown.
 * @param game Runs work on the game thread.
 * @param server Describes the server as a whole. Called on the game thread.
 * @param enabled Whether the dashboard is on. When it is off, [start] schedules nothing.
 * @param clock Tells how old a snapshot is.
 * @param news What happened to the bots of [world].
 * @param bosses How often the bots of [world] have killed each boss.
 * @author cbartram
 */
class BotDashboardSnapshots @JvmOverloads constructor(private val world: World,
                                                       private val game: GameService,
                                                       private val server: Supplier<ServerSnapshot>,
                                                       private val enabled: Boolean,
                                                       private val clock: Clock = Clock.systemUTC(),
                                                       private val news: BotNews = BotNews.live,
                                                       private val bosses: BossKillBoard = BossKillBoard.live) {

    companion object {
        private val logger = LogManager.getLogger(BotDashboardSnapshots::class.java)

        /**
         * How many ticks pass between two snapshots of the fleet, or of a bot that is watched.
         */
        const val FLEET_TICKS = 2

        /**
         * How old a snapshot may be and still count as current, which is as old as one gets while it is watched.
         */
        private val MAXIMUM_AGE = Duration.ofMillis(600L * FLEET_TICKS)
    }

    /**
     * Whoever follows one bot, and the last snapshot they share.
     */
    private class BotWatch {

        /**
         * Whoever receives each new snapshot of the bot.
         */
        val watchers = CopyOnWriteArrayList<Consumer<Optional<BotDetailSnapshot>>>()

        /**
         * The last snapshot, or `null` before the first. Game thread only.
         */
        var latest: Optional<BotDetailSnapshot>? = null

        /**
         * The world tick [latest] was built on. Game thread only.
         */
        var tick = 0L

        /**
         * Whether the bot could not be read, so that it is logged once. Game thread only.
         */
        var failed = false
    }

    /**
     * The last fleet snapshot that was built, however long ago, or `null` before the first.
     */
    @Volatile
    private var latest: BotFleetSnapshot? = null

    /**
     * The last snapshot that was asked for on its own, shared by everybody who asks before it is built.
     */
    private var requested: CompletableFuture<BotFleetSnapshot>? = null

    /**
     * What the bots own is worth.
     */
    private val wealth = BotWealth(world)

    /**
     * Whoever receives each new snapshot.
     */
    private val watchers = CopyOnWriteArrayList<Consumer<BotFleetSnapshot>>()

    /**
     * The bots that somebody follows, by username. Whether they are online makes no difference.
     */
    private val watchedBots = ConcurrentHashMap<String, BotWatch>()

    /**
     * The usernames of bots that could not be read, so each is logged once.
     */
    private val unreadable = HashSet<String>()

    /**
     * Whether the boss groups could not be read, so that it is logged once.
     */
    private var groupsFailed = false

    /**
     * Sends new snapshots to the watchers every [FLEET_TICKS] ticks, and does nothing while there are none.
     */
    private val refresh = object : Task(true, FLEET_TICKS) {
        override fun execute() {
            // The fleet comes last. It is large, and a browser that is still receiving it would always miss its bot.
            watchedBots.forEach { (username, watch) -> refreshBot(username, watch) }
            if (watchers.isEmpty()) return
            val fleet = buildFleet()
            watchers.forEach { it.accept(fleet) }
        }
    }

    /**
     * Starts sending snapshots to watchers if the dashboard is enabled. Calling it again has no effect. Game thread
     * only.
     */
    fun start() {
        if (enabled) world.schedule(refresh)
    }

    /**
     * Sends every new fleet snapshot to [watcher] until [unwatch]. Safe to call from any thread.
     *
     * @param watcher Called on the game thread, so it must hand the snapshot to another thread and return at once.
     */
    fun watch(watcher: Consumer<BotFleetSnapshot>) {
        watchers += watcher
    }

    /**
     * Stops sending snapshots to [watcher], the same instance that was passed to [watch]. Safe to call from any thread.
     */
    fun unwatch(watcher: Consumer<BotFleetSnapshot>) {
        watchers -= watcher
    }

    /**
     * Sends everything about one bot to [watcher], once as soon as possible and then every [FLEET_TICKS] ticks, until
     * [unwatch]. Everybody who watches the same bot gets the same snapshots. Safe to call from any thread.
     *
     * @param username The exact username, as in [BotFleetRow.username].
     * @param watcher Called on the game thread, so it must hand the snapshot to another thread and return at once. It
     * gets an empty one each time no bot of that name is online, and hears from the bot again once it is back.
     */
    fun watch(username: String, watcher: Consumer<Optional<BotDetailSnapshot>>) {
        watchedBots.compute(username) { _, watch -> (watch ?: BotWatch()).also { it.watchers += watcher } }
        game.sync(Supplier {
            // Nothing is built for a watch that has ended by now.
            watchedBots[username]?.let { watcher.accept(sharedBot(username, it)) }
        })
    }

    /**
     * Stops sending the bot's snapshots to [watcher], the same instance that was passed to [watch]. Safe to call from
     * any thread.
     */
    fun unwatch(username: String, watcher: Consumer<Optional<BotDetailSnapshot>>) {
        watchedBots.computeIfPresent(username) { _, watch ->
            watch.watchers -= watcher
            watch.takeUnless { it.watchers.isEmpty() }
        }
    }

    /**
     * Finds out what every bot is doing now, whether or not anybody is watching. Safe to call from any thread.
     *
     * @return The last snapshot if it is recent enough, otherwise one that the game thread builds on its next tick. The
     * future is the caller's own. Its callbacks run on the game thread unless they name an executor.
     */
    @Synchronized
    fun current(): CompletableFuture<BotFleetSnapshot> {
        latest?.let { if (isCurrent(it)) return CompletableFuture.completedFuture(it) }
        val waiting = requested?.takeUnless { it.isDone } ?: game.sync(Supplier { buildFleet() }).also { requested = it }
        return waiting.copy()
    }

    /**
     * Reads everything about one bot. Safe to call from any thread.
     *
     * @param username The exact username, as in [BotFleetRow.username].
     * @return What the game thread finds on its next tick, or at once when this is the game thread. While somebody
     * watches the bot it is the snapshot they share, at most [FLEET_TICKS] ticks old. Empty when no bot of that name is
     * online, which includes players who are not bots. Callbacks on the future run on the game thread unless they name
     * an executor.
     */
    fun detail(username: String): CompletableFuture<Optional<BotDetailSnapshot>> = game.sync(Supplier {
        watchedBots[username]?.let { sharedBot(username, it) } ?: buildBot(username)
    })

    /**
     * The last snapshot of a bot that is watched if it is recent enough, otherwise a new one.
     */
    private fun sharedBot(username: String, watch: BotWatch): Optional<BotDetailSnapshot> =
        watch.latest?.takeIf { world.currentTick - watch.tick <= FLEET_TICKS } ?: buildBot(username, watch)

    /**
     * Builds a new snapshot for everybody who watches one bot. They hear nothing while the bot cannot be read.
     */
    private fun refreshBot(username: String, watch: BotWatch) {
        // Whoever began to watch on this tick has the snapshot that was built for them.
        if (watch.latest != null && watch.tick == world.currentTick) return
        val bot = try {
            buildBot(username, watch)
        } catch (e: Exception) {
            if (!watch.failed) {
                watch.failed = true
                logger.warn("{} is not updated on the bot dashboard, its state could not be read.", username, e)
            }
            return
        }
        watch.watchers.forEach { it.accept(bot) }
    }

    private fun buildBot(username: String, watch: BotWatch) = buildBot(username).also {
        watch.latest = it
        watch.tick = world.currentTick
    }

    /**
     * Reads everything about one bot, or nothing if it is not online.
     */
    private fun buildBot(username: String): Optional<BotDetailSnapshot> = world.getPlayer(username).flatMap { player ->
        Optional.ofNullable(shown(player)).map {
            BotDetailSnapshot.of(it, row(it), world.currentTick, clock.instant())
        }
    }

    /**
     * A snapshot from the future means that the clock was set back, so its age is unknown.
     */
    private fun isCurrent(fleet: BotFleetSnapshot): Boolean {
        val age = Duration.between(fleet.time, clock.instant())
        return !age.isNegative && age <= MAXIMUM_AGE
    }

    /**
     * Reads every online bot into a snapshot that becomes the [latest]. One that cannot be read is logged and left
     * out, so it never hides the others.
     */
    private fun buildFleet(): BotFleetSnapshot {
        val rows = ImmutableList.builder<BotFleetRow>()
        val activities = HashMap<String, Int>()
        val zones = HashMap<String, Int>()
        val scripts = HashMap<String, Int>()
        val bots = ArrayList<Bot>()
        for (player in world.players) {
            val bot = shown(player) ?: continue
            val row = try {
                row(bot)
            } catch (e: Exception) {
                if (unreadable.add(bot.username)) {
                    logger.warn("Leaving {} out of the bot dashboard, its state could not be read.", bot.username, e)
                }
                continue
            }
            rows.add(row)
            bots += bot
            row.activity?.let { activities.merge(it, 1, Int::plus) }
            row.zone?.let { zones.merge(it, 1, Int::plus) }
            row.script?.let { scripts.merge(it, 1, Int::plus) }
        }
        wealth.prune()
        return BotFleetSnapshot(world.currentTick, clock.instant(), server.get(), rows.build(),
            ImmutableMap.copyOf(activities), ImmutableMap.copyOf(zones), ImmutableMap.copyOf(scripts), news.latest(),
            bosses.standings(), bossGroups(bots)).also { latest = it }
    }

    /**
     * Finds the groups that go for a boss. If that fails it is logged once, and the rest of the fleet goes without them.
     */
    private fun bossGroups(bots: List<Bot>): List<BossGroupSnapshot> = try {
        BossGroupSnapshot.of(bots)
    } catch (e: Exception) {
        if (!groupsFailed) logger.warn("The boss groups are missing on the bot dashboard.", e)
        groupsFailed = true
        emptyList()
    }

    /**
     * The player as a bot if it belongs on the dashboard: a server bot, or a developer account that runs a script.
     */
    private fun shown(player: Player): Bot? = (player as? Bot)?.takeIf { it.isBot || it.isAutomationActive }

    private fun row(bot: Bot): BotFleetRow {
        val script = bot.scriptStack.current()
        val subZone = (script as? ZonedBotScript)?.workingZone
        val zone = subZone?.parent?.invoke(bot) ?: bot.zone
        val position = bot.position
        val diary = bot.memory.diary
        val minutes = diary.current().map { (it.elapsedMillis / 60_000).toInt() }.orElse(null)
        val goals = bot.memory.goals
        return BotFleetRow(
            username = bot.username,
            combatLevel = bot.combatLevel,
            totalLevel = totalLevel(bot.skills),
            personality = bot.personality.type.name,
            activity = diary.openActivity(),
            script = script?.let { scriptName(it) },
            zone = zone?.name,
            subZone = subZone?.name,
            position = DashboardPosition(position.x, position.y, position.z),
            automation = bot.isAutomationActive,
            minutes = minutes,
            aim = if (goals.hasAim()) {
                FleetAim(Skill.getName(goals.aimSkill()), bot.skills.getSkill(goals.aimSkill()).staticLevel,
                    goals.aimTarget())
            } else null,
            hourlyExperience = if (minutes != null && minutes > 0) {
                (60 * diary.openRate(bot.skills.sumOf { it.experience.toLong() })).roundToLong()
            } else null,
            wealth = wealth.of(bot))
    }
}
