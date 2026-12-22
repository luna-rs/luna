package api.bot.script

import api.bot.BotCoroutineContext
import api.bot.GameCoroutineScope
import api.bot.Suspendable.naturalMicroDelay
import api.bot.action.BotCombatActionHandler
import api.predef.*
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.script.BotScriptSnapshot
import io.luna.game.model.mob.bot.script.BotScriptStack
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * A coroutine-driven base class for bot behavior scripts.
 *
 * A script represents one logical bot behavior, such as woodcutting, fishing, combat, banking, trading, travelling,
 * or PK scouting. Scripts are owned by a [BotScriptStack], executed on the game coroutine scope, and may suspend while
 * waiting for navigation, interactions, delays, widgets, or other bot actions.
 *
 * Scripts follow this lifecycle:
 * 1. [start] launches the script coroutine.
 * 2. [init] runs before the main loop.
 * 3. [run] is called repeatedly while the bot is active.
 * 4. Returning `true` from [run] finishes the script normally.
 * 5. [finish] runs before the coroutine exits, including after pause or termination cancellation.
 * 6. [completed] runs after [finish] only when the script was not paused or terminated.
 *
 * Scripts can be paused and later resumed. When a paused script is started again, [init] receives `resumed = true`,
 * allowing subclasses to rebuild temporary state before continuing.
 *
 * The [snapshot] function exposes persistent script state so scripts can be saved and restored across sessions.
 *
 * @param T The snapshot type used to persist this script's state.
 * @property bot The bot controlled by this script.
 * @author lare96
 */
abstract class BotScript(bot: Bot) : AbstractBotScript(bot) {

    /**
     * Selected training skill, or minus one for combined combat training. Ordinary work and profit sessions
     * leave this unset. Invalid saved values are ignored rather than accessing a nonexistent skill.
     */
    var trainingGoal: Int? = null
        set(value) {
            field = value?.takeIf { it in -1..20 }
        }

    /**
     * Explicit elective gathering purpose, absent from training and personal input acquisition.
     */
    var profitGathering: ProfitGatheringGoal? = null

    /**
     * Whether [run] has committed to another work pass after startup.
     */
    internal var workContinued = false
        private set

    /**
     * Whether the web walker may spend coins while this script owns part of the stack.
     */
    open val allowsPaidTravel: Boolean = true

    /**
     * Whether this script means to go to places that no trip leads out of, such as a clue behind a gate that the bot can't
     * open. Its walks may then end in a recovery teleport there, and it needs another one to leave.
     */
    open val visitsClosedPlaces: Boolean = false

    /**
     * Allows an existing native action to settle before a failed economic review ends the session.
     */
    open fun profitGatheringReady(): Boolean = profitGathering?.canContinue(bot) != false

    private fun releaseProfitGathering() {
        val goal = profitGathering ?: return
        if (bot.scriptStack.current() === this) {
            goal.observe(bot)
            bot.actions.interruptWeak()
        }
        goal.release()
    }

    /**
     * Ends training when its selected skill or combat build no longer needs experience.
     * The shared policy preserves competitive skillers' maximum-experience goals beyond level 99.
     */
    fun trainingComplete(): Boolean = when (val goal = trainingGoal) {
        null -> false
        -1 -> BotCombatActionHandler.wantedCombatSkills(bot).isEmpty()
        else -> !BotCombatActionHandler.wantsToTrain(bot, goal)
    }

    /**
     * Shared entry conditions for ordinary work, combat work, and lifecycle-only scripts.
     * Combat permits fighting and escape decisions, but still respects death, locks and strong actions.
     * NONE is reserved for scripts such as logout whose underlying operation owns these checks.
     * Reflex scripts use their independent lifecycle and are unaffected by these conditions.
     *
     * @author lare96
     */
    enum class ActionSafety {
        NON_COMBAT,
        COMBAT,
        NONE;

        /**
         * Evaluates live state for this policy without suspending or changing native actions.
         */
        fun allows(bot: Bot): Boolean = this == NONE || (bot.health > 0 && !bot.isLocked &&
            bot.actions.size(ActionType.STRONG) == 0 && (this == COMBAT || !bot.combat.inCombat()))

        /**
         * Waits cooperatively for this policy, aborting if the bot leaves the active world.
         * Reusable by action handlers that must recheck after their own suspensions.
         */
        suspend fun await(bot: Bot): Boolean {
            coroutineContext.ensureActive()
            while (bot.state == EntityState.ACTIVE) {
                if (allows(bot)) return true
                bot.naturalMicroDelay()
                coroutineContext.ensureActive()
            }
            return false
        }
    }

    /**
     * Conditions required before initialization, resumption and each execution cycle.
     * Subclasses that deliberately fight must explicitly opt into COMBAT.
     */
    protected open val actionSafety = ActionSafety.NON_COMBAT

    /**
     * Checks current state immediately before starting an action. Weak actions are left to the
     * activity: they may represent ongoing production or the combat action this script maintains.
     * A successful check does not remain valid across a coroutine suspension.
     */
    protected fun isActionSafe(safety: ActionSafety = actionSafety): Boolean = safety.allows(bot)

    /**
     * Defers an entry point until native actions and recovery have settled, without consuming
     * an activity's retry budget. Cancellation remains cooperative and never blocks cleanup.
     * Shared suspendable pipelines recheck this after travel and before invoking activity hooks.
     */
    protected open suspend fun awaitActionSafety(safety: ActionSafety = actionSafety): Boolean = safety.await(bot)

    /**
     * Item ids that [game.bot.scripts.LootItemReflexScript] leaves on the ground while this script runs. A script whose
     * work puts its own supplies on the ground, like lighting a log, lists them here so the bot doesn't stop to pick
     * them back up.
     */
    open val ignoredLoot: Set<Int> = emptySet()

    /**
     * Restricts reactive pickups while this activity owns the script stack, including a loot-reflex pause.
     * Ordinary activities accept loot by default; geographic and safety policies can reject it live.
     */
    open fun allowsLoot(item: io.luna.game.model.item.GroundItem): Boolean = true

    /**
     * Returns the saved supply plan, if this activity uses one.
     */
    open fun savedSupplyPlan(): ProductionPlan? = null

    /**
     * Whether automatic retaliation may replace this activity with a combat child. Hazardous non-combat activities
     * handle escape themselves; native attack suppression remains their responsibility.
     */
    open val allowsCombatResponse: Boolean = true

    /**
     * The active skill for opportunistic carried potion use between native actions, or no skilling boost.
     */
    open val potionSkillId: Int? = null

    /**
     * Whether this script has been permanently terminated.
     *
     * Paused scripts may be started again by [start]. Terminated scripts cannot be restarted, even if
     * their coroutine has completed or been cancelled.
     */
    private var terminated = false

    /**
     * When this script last started or resumed, or `null` before its first start.
     */
    var lastStartedAt: Instant? = null
        private set

    /**
     * Initializes this script before the main [run] loop begins.
     *
     * This is called once per successful [start] invocation. If the script was previously paused and is being started
     * again, [resumed] will be `true`.
     *
     * Subclasses can override this to rebuild temporary state, start navigation, select an initial target, open an
     * interface, or perform other setup.
     *
     * Returning `true` skips the main [run] loop and allows the script coroutine to finish immediately.
     * Returning `false` allows normal script execution to continue.
     *
     * @param resumed `true` if this script is being restarted after a pause, otherwise `false`.
     * @return `true` to finish during initialization, or `false` to enter the main [run] loop.
     */
    open suspend fun init(resumed: Boolean): Boolean = false // todo invert this.. confusing

    /**
     * Executes one cycle of this script.
     *
     * This function is called repeatedly while the bot remains [EntityState.ACTIVE] and this script's coroutine
     * remains active. Returning `false` keeps the script alive and allows another cycle to run.
     *
     * Returning `true` exits the loop and lets the script finish normally.
     *
     * Implementations may suspend freely, but should avoid blocking work because scripts execute through the game
     * coroutine system.
     *
     * @return `true` if the script should finish, otherwise `false` to keep running.
     */
    abstract suspend fun run(): Boolean

    /**
     * Finalizes this script before its coroutine exits.
     *
     * This is called from a `finally` block, so it runs after normal completion, initialization exit, pause cancellation,
     * and termination cancellation.
     *
     * Subclasses can override this to clear temporary state, close interfaces, stop movement, reset flags,
     * release resources, or undo script-specific context.
     */
    open suspend fun finish() {}

    /**
     * Called after [finish] when this script completes normally. Not called when the script is paused or terminated.
     *
     * Subclasses can override this to queue follow-up activities.
     */
    open suspend fun completed() {}

    /**
     * Handles the funded output of a normally completed profit-gathering trip.
     */
    protected open fun completedProfitGathering(goal: ProfitGatheringGoal) {
        goal.completed(bot)
    }

    /**
     * Called immediately before a running script is paused.
     *
     * This hook is invoked by [pause] before the active coroutine is cancelled. Subclasses can override it to save
     * volatile state, stop temporary behavior, clear local targets, or mark that the script should rebuild
     * context when resumed.
     */
    open fun paused() {}

    /**
     * Produces a snapshot of this script's persistent state.
     *
     * The returned value is wrapped in a [BotScriptSnapshot] by the owning [BotScriptStack] and stored
     * with the bot so the script can be restored later.
     *
     * Implementations should capture minimal serializable state only. Avoid storing live world objects,
     * active coroutine state, entity references, or other runtime-only objects that cannot safely survive
     * logout, restart, or reload.
     *
     * @return A snapshot representing this script's persistent state.
     */
    abstract fun snapshot(): BotScriptData?

    /**
     * Starts this script if it is not already running and has not been terminated.
     *
     * Starting launches a new coroutine on [api.bot.GameCoroutineScope]. The coroutine calls [init], then loops
     * through [run] until the bot becomes inactive, the coroutine is cancelled, or [run] returns `true`.
     * [finish] is always called before the coroutine exits, followed by [completed] if the script wasn't paused or
     * terminated.
     *
     * If this script was previously paused, [init] receives `resumed = true`. If this script is already running or has
     * been permanently terminated, no new coroutine is launched.
     *
     * @return `true` if a new script coroutine was started, otherwise `false`.
     */
    fun start(): Boolean {
        if (trainingComplete()) {
            terminated = true
            return false
        }
        if (progress?.isActive != true && !terminated) {
            val wasPaused = isPaused()
            bot.log("Running script {${javaClass.name}}.")
            /**
             * Set progress before starting the job. On the game thread, the job runs up to its first suspension
             * inline, so stop() needs progress to already be set if it's called during init.
             */
            val job = GameCoroutineScope.launch(BotCoroutineContext(bot), start = CoroutineStart.LAZY) {
                try {
                    if (!profitGatheringReady() || bot.state != EntityState.ACTIVE || !awaitActionSafety() || init(wasPaused)) {
                        return@launch
                    }
                    var passTick = world.currentTick
                    while (bot.state == EntityState.ACTIVE && isActive) {
                        // A pass that already waited a tick needs no extra one; an instant pass still yields.
                        if (world.currentTick == passTick) yield()
                        passTick = world.currentTick
                            if (!profitGatheringReady()) {
                                if (bot.scriptStack.current() === this@BotScript) bot.actions.interruptWeak()
                                break
                            }
                        if (bot.state != EntityState.ACTIVE || !awaitActionSafety()) break
                        if (actionSafety == ActionSafety.NON_COMBAT && handler.potions.drinkSupport(potionSkillId)) {
                            bot.naturalMicroDelay()
                            continue
                        }
                        val completed = run()
                        if (completed) {
                            terminated = true
                            break
                        }
                        workContinued = true
                    }
                } catch (e: CancellationException) {
                    // An externally cancelled job may be paused, or already replaced by a resumed job.
                    // Only an exception from a still-active coroutine should terminate the script.
                    if (isActive) {
                        stop()
                    }
                    throw e
                } catch (e: Exception) {
                    logger.catching(e)
                    stop()
                } finally {
                    val normalExit = isActive
                    var productionSaleQueued = false
                    try {
                        finish()
                    } finally {
                        releaseProfitGathering()
                        if (this@BotScript is InventoryBotScript) productionSaleQueued = finishPlannedProduction()
                    }
                    if (normalExit && !productionSaleQueued) {
                        val gathering = profitGathering
                        if (gathering != null) completedProfitGathering(gathering) else completed()
                    }
                }
            }
            progress = job
            lastStartedAt = Instant.now()
            job.start()
            return true
        }
        return false
    }

    /**
     * Pauses this script by cancelling its active coroutine.
     *
     * Pausing is temporary. A paused script can be started again later, and [init] will receive `resumed = true` on
     * the next successful [start].
     *
     * Cancellation causes the coroutine to exit through its `finally` block, so [finish] is still called.
     * If this script is not currently running, this method does nothing.
     *
     * @return `true` if the script was running and pause cancellation was requested, otherwise `false`.
     */
    fun pause(): Boolean {
        if (isRunning()) {
            releaseProfitGathering()
            bot.log("Pausing script {${javaClass.name}}.")
            paused()
            progress?.cancel()
            return true
        }
        return false
    }

    /**
     * Permanently stops this script by cancelling its active coroutine and preventing future restarts.
     *
     * Unlike [pause], termination is final for this script instance. Once terminated, [start] will no longer launch
     * a coroutine for it.
     *
     * Cancellation still exits through the coroutine's `finally` block, so [finish] is called.
     *
     * @return `true` if the script wasn't already terminated and termination was requested, otherwise `false`.
     */
    fun stop(): Boolean {
        releaseProfitGathering()
        if (isRunning() || isPaused()) {
            bot.log("Terminating script {${javaClass.name}}.")
            terminated = true
            progress?.cancel()
            return true
        }
        return false
    }

    /**
     * Returns whether this script is currently paused.
     *
     * A script is considered paused when its most recent coroutine job was cancelled, and it's not terminated.
     *
     * @return `true` if the most recent script job was cancelled and this script hasn't been terminated, otherwise `false`.
     */
    fun isPaused(): Boolean {
        return progress?.isCancelled == true && !terminated
    }

    /**
     * Returns whether this script completed normally.
     *
     * A script is considered finished when it has a job, that job has completed, and that job was not
     * cancelled. Paused and terminated scripts are not considered finished because both states cancel the
     * active coroutine.
     *
     * @return `true` if the script completed without cancellation, otherwise `false`.
     */
    fun isFinished(): Boolean {
        return progress != null && progress!!.isCompleted && !isPaused()
    }

    /**
     * Returns whether this script is currently paused.
     *
     * A script is considered paused when its most recent coroutine job was cancelled, and it's not terminated.
     *
     * @return `true` if the most recent script job was cancelled and this script hasn't been terminated, otherwise `false`.
     */
    fun isTerminated(): Boolean {
        return progress?.isCancelled == true && terminated
    }
}
