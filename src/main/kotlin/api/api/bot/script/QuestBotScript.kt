package api.bot.script

import api.bot.quest.QuestAttempt
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * A script that completes one quest within a time-limited attempt, and waits out a cooldown before it is picked again
 * after a failure.
 *
 * Each [run] is one pass of the attempt:
 * 1. A quest that is already [questComplete] finishes the script.
 * 2. The objective goes back to [startObjective], unless the quest [keepsObjective].
 * 3. [executeQuest] runs through [attempt], within [attemptDeadline].
 * 4. An unfinished pass records its failure and [retryCooldown] if [recordsFailure] agrees.
 * 5. The script finishes either way. The cooldown, not a rerun, decides when the quest is tried again.
 *
 * A pause cancels the pass. That is not a failure: nothing is recorded, and the resumed pass keeps the same deadline.
 * Quest progress lives in the quest's varps, inventory and position, so [executeQuest] finds its next step from them on
 * every pass. Anything a quest changes for the length of a pass, such as a reflex flag, belongs in a `try`/`finally`
 * inside [executeQuest], which runs on success, failure, timeout and pause alike.
 *
 * The quest's steps, eligibility, combat and saved data stay in the subclass. [attempt] tracks the [objective]
 * ([QuestAttempt.note] also logs it) and runs bounded steps ([QuestAttempt.step]).
 *
 * @author TheLining
 */
abstract class QuestBotScript(bot: Bot) : BotScript(bot) {

    /**
     * The quest's name, which starts every attempt log line.
     */
    protected abstract val questName: String

    /**
     * The wall-clock time the attempt ends, normally the saved data's `deadline`. Read at the start of each pass.
     */
    protected abstract val attemptDeadline: Long

    /**
     * How long the quest waits after a recorded failure before it can be picked again.
     */
    protected abstract val retryCooldown: Duration

    /**
     * The quest's current stage, as a failure reports it.
     */
    protected abstract fun questStage(): Int

    /**
     * Whether this script has nothing left to do.
     */
    protected abstract fun questComplete(): Boolean

    /**
     * Writes the time the quest may be picked again to the script's retry attribute.
     */
    protected abstract fun setRetryAt(timestamp: Long)

    /**
     * Works on the quest within the deadline, once per pass.
     *
     * @return `true` once the attempt has finished, or `false` to give up.
     */
    protected abstract suspend fun executeQuest(): Boolean

    /**
     * What a failure reports before the attempt notes an objective.
     */
    protected open val startObjective = "start the quest"

    /**
     * Whether a pass resumed after a pause keeps the objective noted before the pause, instead of [startObjective].
     */
    protected open val keepsObjective = false

    /**
     * The time a pass still gets once the deadline has passed (see [QuestAttempt]). A quest that saves no deadline sets
     * [attemptDeadline] to zero and its whole budget here, so every pass gets the full time.
     */
    protected open val minimumAttemptTime = Duration.ZERO

    /**
     * Whether an unfinished pass records its failure and cooldown. By default a quest that completed as its time ran
     * out records nothing.
     */
    protected open fun recordsFailure(): Boolean = !questComplete()

    /**
     * This script's attempt, built on first use so that it reads the subclass's settings after construction.
     */
    protected val attempt by lazy {
        QuestAttempt(bot, questName, { attemptDeadline }, retryCooldown, ::setRetryAt, ::questStage, ::recordsFailure,
            minimumAttemptTime).also { it.objective = startObjective }
    }

    /**
     * What the attempt is doing now, as a failure reports it. Setting it does not log; [QuestAttempt.note] does.
     */
    protected var objective: String
        get() = attempt.objective
        set(value) {
            attempt.objective = value
        }

    /**
     * The last recorded failure, or `null` if none was recorded.
     */
    val failure: String?
        get() = attempt.failure

    final override suspend fun run(): Boolean {
        if (questComplete()) return true
        if (!keepsObjective) objective = startObjective
        attempt.run(::executeQuest)
        return true
    }
}
