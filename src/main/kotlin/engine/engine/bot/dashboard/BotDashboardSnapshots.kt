package engine.bot.dashboard

import api.bot.script.BotScript
import api.bot.script.ZonedBotScript
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import io.luna.game.task.Task
import org.apache.logging.log4j.LogManager
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * Builds the bot dashboard's snapshots on the game thread and publishes them to every other thread.
 *
 * Bot state is only safe to read on the game thread, so other threads call [fleet] and never touch a [Bot].
 *
 * @param world The world whose bots are shown.
 * @param enabled Whether the dashboard is on. When it is off, [start] schedules nothing.
 * @author cbartram
 */
class BotDashboardSnapshots(private val world: World, private val enabled: Boolean) {

    companion object {
        private val logger = LogManager.getLogger(BotDashboardSnapshots::class.java)

        /**
         * How many ticks pass between two fleet snapshots.
         */
        const val FLEET_TICKS = 2
    }

    /**
     * The latest fleet snapshot.
     */
    private val fleet = AtomicReference(BotFleetSnapshot.EMPTY)

    /**
     * The usernames of bots that could not be read, so each is logged once.
     */
    private val unreadable = HashSet<String>()

    /**
     * Publishes a new fleet snapshot at once, then every [FLEET_TICKS] ticks.
     */
    private val refresh = object : Task(true, FLEET_TICKS) {
        override fun execute() = fleet.set(buildFleet())
    }

    /**
     * Starts publishing snapshots if the dashboard is enabled. Calling it again has no effect. Game thread only.
     */
    fun start() {
        if (enabled) world.schedule(refresh)
    }

    /**
     * @return The latest fleet snapshot, or [BotFleetSnapshot.EMPTY] before the first. Safe to call from any thread.
     */
    fun fleet(): BotFleetSnapshot = fleet.get()

    /**
     * Reads every online bot. One that cannot be read is logged and left out, so it never hides the others.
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
        return BotFleetSnapshot(world.currentTick, Instant.now(), rows.build(), ImmutableMap.copyOf(activities),
            ImmutableMap.copyOf(zones), ImmutableMap.copyOf(scripts))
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
            x = position.x,
            y = position.y,
            plane = position.z,
            automation = bot.isAutomationActive)
    }

    /**
     * The script's class name. An anonymous script has none, so it goes by the class that declares it, such as
     * `MinigameCoordinator`.
     */
    private fun name(script: BotScript): String =
        script.javaClass.simpleName.ifEmpty { script.javaClass.name.substringAfterLast('.').substringBefore('$') }
}
