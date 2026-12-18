package engine.bot.dashboard

import api.bot.script.BotScript
import api.bot.script.ZonedBotScript
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import io.luna.game.task.Task
import org.apache.logging.log4j.LogManager
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer
import java.util.function.Supplier

/**
 * Builds the bot dashboard's snapshots on the game thread and publishes them to every other thread.
 *
 * Bot state is only safe to read on the game thread, so other threads [watch] the snapshots or ask for the [current]
 * one, and never touch a [Bot]. Nothing is built while nobody does either.
 *
 * @param world The world whose bots are shown.
 * @param game Runs work on the game thread.
 * @param enabled Whether the dashboard is on. When it is off, [start] schedules nothing.
 * @param clock Tells how old a snapshot is.
 * @author cbartram
 */
class BotDashboardSnapshots @JvmOverloads constructor(private val world: World,
                                                       private val game: GameService,
                                                       private val enabled: Boolean,
                                                       private val clock: Clock = Clock.systemUTC()) {

    companion object {
        private val logger = LogManager.getLogger(BotDashboardSnapshots::class.java)

        /**
         * How many ticks pass between two fleet snapshots.
         */
        const val FLEET_TICKS = 2

        /**
         * How old a snapshot may be and still count as current, which is as old as one gets while it is watched.
         */
        private val MAXIMUM_AGE = Duration.ofMillis(600L * FLEET_TICKS)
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
     * Whoever receives each new snapshot.
     */
    private val watchers = CopyOnWriteArrayList<Consumer<BotFleetSnapshot>>()

    /**
     * The usernames of bots that could not be read, so each is logged once.
     */
    private val unreadable = HashSet<String>()

    /**
     * Sends a new fleet snapshot to the watchers every [FLEET_TICKS] ticks, and does nothing while there are none.
     */
    private val refresh = object : Task(true, FLEET_TICKS) {
        override fun execute() {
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
        for (player in world.players) {
            if (player !is Bot || !player.isBot && !player.isAutomationActive) continue
            val row = try {
                row(player)
            } catch (e: Exception) {
                if (unreadable.add(player.username)) {
                    logger.warn("Leaving {} out of the bot dashboard, its state could not be read.", player.username, e)
                }
                continue
            }
            rows.add(row)
            row.activity?.let { activities.merge(it, 1, Int::plus) }
            row.zone?.let { zones.merge(it, 1, Int::plus) }
            row.script?.let { scripts.merge(it, 1, Int::plus) }
        }
        return BotFleetSnapshot(world.currentTick, clock.instant(), rows.build(), ImmutableMap.copyOf(activities),
            ImmutableMap.copyOf(zones), ImmutableMap.copyOf(scripts)).also { latest = it }
    }

    private fun row(bot: Bot): BotFleetRow {
        val script = bot.scriptStack.current()
        val subZone = (script as? ZonedBotScript)?.workingZone
        val zone = subZone?.parent?.invoke(bot) ?: bot.zone
        val position = bot.position
        return BotFleetRow(
            username = bot.username,
            combatLevel = bot.combatLevel,
            totalLevel = bot.skills.sumOf { it.staticLevel },
            personality = bot.personality.type.name,
            activity = bot.memory.diary.openActivity(),
            script = script?.let { name(it) },
            zone = zone?.name,
            subZone = subZone?.name,
            position = DashboardPosition(position.x, position.y, position.z),
            automation = bot.isAutomationActive)
    }

    /**
     * The script's class name. An anonymous script has none, so it goes by the class that declares it, such as
     * `MinigameCoordinator`.
     */
    private fun name(script: BotScript): String =
        script.javaClass.simpleName.ifEmpty { script.javaClass.name.substringAfterLast('.').substringBefore('$') }
}
