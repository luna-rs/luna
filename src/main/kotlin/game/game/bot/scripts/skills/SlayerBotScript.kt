package game.bot.scripts.skills

import api.bot.Suspendable.delay
import api.bot.action.BotEnchantedGem
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.bot.coordinator.skill.SlayerScriptFactory
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.SlayerStage
import game.bot.scripts.DruidPouchBotScript
import game.bot.scripts.ElementalWorkshopBotScript
import game.bot.scripts.combat.npc.SlayerKit
import game.skill.slayer.ActiveSlayerTask
import game.skill.slayer.Slayer.TURAEL_BOT_REPLACEMENT
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.OptionDialogue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Requests a native Slayer assignment, then queues the existing assignment-bound NPC combat script.
 * Successful task completion returns to an eligible, mapped master within a bounded session.
 * Turael can replace an assignment blocked by the bot's levels or mapped camps.
 * Interrupted trips and temporary shortages leave the assignment available for a later visit.
 * The continuation and native task persist independently, so relogging never creates a fresh task.
 * A bot without an enchanted gem buys one from the master who gives it a task, or else wants one for a later
 * shopping trip.
 *
 * @property deadline Absolute session expiry, including queued combat and time offline.
 * @property previousTask Last task/master checkpoint used to detect a combat session with no progress.
 * @property previousRemaining Remaining kills before the preceding combat session.
 * @property readyOnly Whether the outing needs a camp that can run with the bot's current supplies.
 * @author lare96
 */
class SlayerBotScript private constructor(
    bot: Bot,
    private val deadline: Long,
    private var previousTask: String?,
    private val previousRemaining: Int,
    private val readyOnly: Boolean
) : BotScript(bot) {
    /**
     * Creates a new bounded Slayer session; native assignments are reused whenever present.
     */
    constructor(bot: Bot, duration: Duration) : this(bot, duration, readyOnly = false)

    internal constructor(bot: Bot, duration: Duration, readyOnly: Boolean) : this(bot,
        System.currentTimeMillis() + duration.inWholeMilliseconds, null, -1, readyOnly)

    /**
     * Restores only dispatch state, leaving native assignment persistence authoritative.
     */
    constructor(bot: Bot, data: SlayerData) : this(bot, data.deadline, data.previousTask, data.previousRemaining, data.readyOnly) {
        dispatched = data.dispatched
        dispatchedAt = data.dispatchedAt
        openingProgress = data.openingProgress
        openingFailures = data.openingFailures
    }

    /**
     * A saved dispatcher that already queued combat must not enqueue the same pair again on restoration.
     */
    private var dispatched = false
    private var dispatchedAt = -1L
    private var openingProgress = -1L
    private var openingFailures = -1

    /**
      * Consume the checkpoint before any suspension. Time offline cannot turn a short trip into a failure.
      * Native progress and the failure count also prevent an older checkpoint charging a later assignment.
      */
    internal fun reconcile(task: ActiveSlayerTask?, onlineNow: Long, safe: Boolean): SlayerStage? {
        val prior = previousTask ?: return null
        previousTask = null
        if (task == null) return SlayerStage.COMPLETED
        if (prior != key(task)) return null
        if (task.remaining < previousRemaining) return SlayerStage.PROGRESS
        if (!safe || task.remaining != previousRemaining || task.lastProgressAt != openingProgress ||
            task.failedAttempts != openingFailures || dispatchedAt < 0L || onlineNow - dispatchedAt < 60_000L)
            return SlayerStage.INTERRUPTED
        task.recordFailedAttempt()
        return SlayerStage.NO_PROGRESS
    }

    /**
     * Whether this invocation opened the master's dialogue and therefore owns its cleanup.
     */
    private var ownsDialogue = false

    /**
     * Returns whether the preceding combat session made no progress on this same native task.
     */
    internal fun noProgress(task: ActiveSlayerTask): Boolean =
        previousTask == key(task) && task.remaining >= previousRemaining

    /**
     * Searches the supplied footprint on every native plane. Town arrivals can be far from a master,
     * and Duradel's upstairs spawn must remain discoverable from Shilo's ground-floor arrival.
     */
    internal fun findMaster(master: SlayerMaster, zone: SubZone): Npc? {
        val center = zone.area.centerPosition
        for (plane in Position.HEIGHT_LEVELS.lowerEndpoint() until Position.HEIGHT_LEVELS.upperEndpoint()) {
            val found = world.locator.findNpcs(Position(center.x, center.y, plane), zone.area.tileRadius, true) {
                it.id == master.id && it.position in zone.area && it.position.z == plane
            }.firstOrNull()
            if (found != null) return found
        }
        return null
    }

    private var visitFailure = SlayerStage.TRAVEL_FAILED

    private fun retry(reason: SlayerStage): Boolean {
        SlayerScriptFactory.delayRetry(bot, reason)
        return true
    }

    private suspend fun visit(master: SlayerMaster, task: ActiveSlayerTask? = null): Boolean {
        if (!SlayerScriptFactory.hasLoadout(bot, readyOnly || task != null)) {
            retry(SlayerStage.NO_LOADOUT)
            return false
        }
        if (!requestAssignment(master, task)) {
            if (bot.activeSlayerTask === task && isActionSafe()) retry(visitFailure)
            return false
        }
        BotProductionMetrics.recordSlayer(if (task == null) SlayerStage.ASSIGNED else SlayerStage.REPLACED)
        return true
    }

    override suspend fun run(): Boolean {
        if (dispatched) return true
        if (previousTask != null) {
            val result = reconcile(bot.activeSlayerTask, bot.memory.now(), isActionSafe() && bot.isAlive)
            if (result == SlayerStage.NO_PROGRESS) return retry(result)
            if (result != null) BotProductionMetrics.recordSlayer(result)
        }
        if (System.currentTimeMillis() >= deadline || !SlayerScriptFactory.canTrain(bot)) return true
        if (readyOnly && !SlayerScriptFactory.canStartGeneral(bot)) return true
        if (!isActionSafe() || SlayerScriptFactory.coolingDown(bot)) return true
        if (bot.activeSlayerTask == null) {
            // Empty native state is the durable master request. Ordinary combat will check it on the next roll.
            if (!SlayerScriptFactory.hasTime((deadline - System.currentTimeMillis()).milliseconds, true)) {
                BotProductionMetrics.recordSlayer(SlayerStage.SHORT_SESSION)
                return true
            }
            val master = SlayerScriptFactory.selectMaster(bot) ?: return retry(SlayerStage.NO_MASTER)
            if (!visit(master)) return true
        }
        var task = bot.activeSlayerTask ?: return true
        if (SlayerScriptFactory.shouldReplaceAtTurael(bot, task)) {
            if (!visit(SlayerMaster.TURAEL, task)) return true
            task = bot.activeSlayerTask ?: return true
            previousTask = null
        }
        // A bot that kept its task from an earlier session has not been to a master's shop to buy a gem.
        BotEnchantedGem.want(bot)
        val remaining = (deadline - System.currentTimeMillis()).milliseconds
        if (!SlayerScriptFactory.hasTime(remaining, false)) return true
        // General combat may recover an unready assignment once, after this outing owns the decision.
        val training = trainingGoal != null && readyOnly
        val goal = trainingGoal?.takeIf { training && it >= 0 }
        val recover = readyOnly && !SlayerScriptFactory.hasReadyCamp(bot, task.task, training, goal)
        if (recover) BotProductionMetrics.recordSlayer(SlayerStage.PREPARATION)
        val openingKills = task.remaining
        val preparation = when {
            readyOnly && !recover -> null
            task.task == SlayerTaskType.SHADE && SlayerScriptFactory.hasLoadout(bot) -> {
                DruidPouchBotScript.select(bot, remaining)
            }
            task.task == SlayerTaskType.SKELETAL_WYVERN -> ElementalWorkshopBotScript.forShield(bot)
            else -> null
        }
        val next = preparation ?: SlayerScriptFactory.combatScript(bot, remaining, readyOnly && !recover, training, goal)
        if (!isActionSafe() || !SlayerScriptFactory.canStartGeneral(bot) || System.currentTimeMillis() >= deadline ||
            bot.activeSlayerTask !== task || task.remaining != openingKills) return true
        if (next == null) {
            if (goal != null && SlayerScriptFactory.hasReadyCamp(bot, task.task)) {
                BotProductionMetrics.recordSlayer(SlayerStage.STYLE_CONFLICT)
                return true
            }
            val reason = if (SlayerKit.missing(bot, task.task).isEmpty()) SlayerStage.NO_CAMP else SlayerStage.MISSING_KIT
            SlayerScriptFactory.delayRetry(bot, reason)
            if (!SlayerScriptFactory.hasReadyCamp(bot, task.task))
                bot.memory.diary.supplyFailure(SKILL_SLAYER)
            task.recordFailedAttempt()
            bot.log("No supported, supply-ready camp for ${task.task}; preserving assignment and streak.")
            return true
        }
        // A supply errand does not count as a combat attempt.
        val continuation = SlayerBotScript(bot, deadline, null, openingKills, readyOnly)
        if (preparation == null) {
            continuation.previousTask = key(task)
            continuation.dispatchedAt = bot.memory.now()
            continuation.openingProgress = task.lastProgressAt
            continuation.openingFailures = task.failedAttempts
        }
        dispatched = true
        if (preparation == null) BotProductionMetrics.recordSlayer(SlayerStage.DISPATCHED)
        bot.scriptStack.softPushHead(continuation.also { it.trainingGoal = trainingGoal })
        bot.scriptStack.softPushHead(next.also { it.trainingGoal = trainingGoal })
        return true
    }

    /**
     * Uses native Talk-to and whitelisted response text. A replacement must still be the same blocked task.
     * Dialogue continuation remains with the normal reflex; missing NPCs or responses fail within a minute.
     */
    private suspend fun requestAssignment(selected: SlayerMaster, replacement: ActiveSlayerTask? = null): Boolean {
        val previousRemaining = replacement?.remaining
        fun needsAssignment() = bot.activeSlayerTask === replacement &&
            (replacement == null || replacement.remaining == previousRemaining)
        fun receivedAssignment() = bot.activeSlayerTask?.let { it !== replacement } == true
        val allowedResponses = if (replacement == null) assignmentResponses
                               else listOf(assignmentResponses.first(), TURAEL_BOT_REPLACEMENT)

        val zone = SlayerScriptFactory.masterZones.getValue(selected)
        if (!handler.webWalkTo(zone) || !awaitActionSafety()) return false
        if (!needsAssignment()) return receivedAssignment()
        if (selected !in SlayerScriptFactory.eligibleMasters(bot.combatLevel, bot.slayer.level)) return false
        visitFailure = SlayerStage.MASTER_MISSING
        val master = findMaster(selected, zone) ?: return false
        visitFailure = SlayerStage.TRAVEL_FAILED
        if (!bot.position.isViewable(master.position) && !handler.webWalkTo(master.position, radius = 2)) return false
        if (!awaitActionSafety()) return false
        if (!needsAssignment()) return receivedAssignment()
        visitFailure = SlayerStage.DIALOGUE_FAILED
        ownsDialogue = true
        if (!handler.interactions.interact(1, master) {
                isActionSafe() && needsAssignment() && System.currentTimeMillis() < deadline
            }) return receivedAssignment()
        val dialogueDeadline = minOf(deadline, System.currentTimeMillis() + 60_000)
        while (System.currentTimeMillis() < dialogueDeadline) {
            if (!isActionSafe()) return false
            if (receivedAssignment()) {
                bot.overlays.closeWindows()
                ownsDialogue = false
                // The master who just gave the task also sells the gem players carry to check on it.
                val supplies = bot.activeSlayerTask?.let { SlayerKit.missing(bot, it.task) }.orEmpty()
                BotEnchantedGem.buy(bot, master, supplies) { isActionSafe() && System.currentTimeMillis() < deadline }
                return true
            }
            if (!needsAssignment()) return false
            if (selected !in SlayerScriptFactory.eligibleMasters(bot.combatLevel, bot.slayer.level)) return false
            val options = bot.overlays[OptionDialogue::class]
            if (options != null) {
                val response = allowedResponses.firstOrNull { response ->
                    options.options.any { it.equals(response, ignoreCase = true) }
                } ?: return false
                if (!handler.widgets.clickDialogueOption(response)) return false
            }
            delay(1.seconds)
        }
        return false
    }

    override suspend fun finish() {
        if (ownsDialogue) {
            bot.overlays.closeWindows()
            ownsDialogue = false
        }
    }

    override fun snapshot() = SlayerData().also {
        it.deadline = deadline
        it.previousTask = previousTask
        it.previousRemaining = previousRemaining
        it.dispatchedAt = dispatchedAt
        it.openingProgress = openingProgress
        it.openingFailures = openingFailures
        it.dispatched = dispatched
        it.readyOnly = readyOnly
    }

    /**
     * Session dispatch checkpoint; NPC combat and native task state use their existing persistence.
     *
     * @author lare96
     */
    class SlayerData : BotScriptData() {
        /**
         * Session expiry used across master visits, combat and restoration.
         */
        var deadline: Long = 0
        /**
         * Previous native task type and assigning master, or null before the first combat session.
         */
        var previousTask: String? = null
        /**
         * Kill count at the preceding dispatch, used to bound repeated failed combat preparation.
         */
        var previousRemaining: Int = -1
        var dispatchedAt: Long = -1L
        var openingProgress: Long = -1L
        var openingFailures: Int = -1

        /**
         * Whether combat and its continuation were already queued before this snapshot.
         */
        var dispatched = false

        /**
         * General outings keep their supply-ready policy after a pause or logout.
         */
        var readyOnly = false

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
            previousTask = data.get("previousTask")?.takeUnless { it.isJsonNull }?.asString
            previousRemaining = data.get("previousRemaining")?.asInt ?: -1
            dispatchedAt = data.get("dispatchedAt")?.asLong ?: -1L
            openingProgress = data.get("openingProgress")?.asLong ?: -1L
            openingFailures = data.get("openingFailures")?.asInt ?: -1
            dispatched = data.get("dispatched")?.asBoolean ?: false
            readyOnly = data.get("readyOnly")?.asBoolean ?: false
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
            previousTask?.let { data.addProperty("previousTask", it) }
            data.addProperty("previousRemaining", previousRemaining)
            if (dispatchedAt >= 0L && previousTask != null) {
                data.addProperty("dispatchedAt", dispatchedAt)
                data.addProperty("openingProgress", openingProgress)
                data.addProperty("openingFailures", openingFailures)
            }
            data.addProperty("dispatched", dispatched)
            if (readyOnly) data.addProperty("readyOnly", true)
        }
    }

    companion object {
        /**
         * Native responses for requesting a fresh assignment.
         */
        private val assignmentResponses = listOf(
            "I need another assignment.", "No that's okay, I'll take a task from you.", "Okay, great!")

        /**
         * Stable dispatch identity used only for progress comparison, never for native task credit.
         */
        private fun key(task: ActiveSlayerTask) = "${task.assignee.name}:${task.task.name}"
    }
}
