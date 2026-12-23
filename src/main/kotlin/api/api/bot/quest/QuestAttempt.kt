package api.bot.quest

import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * One quest bot's attempt at its quest: the deadline it works within, the objective it is on, and the failure and retry
 * cooldown it records when it gives up or runs out of time.
 *
 * A script keeps one attempt and runs each pass of its quest through [run]. The attempt saves nothing itself: the
 * deadline comes from the script's saved data through [deadline], and the cooldown goes to the script's own retry
 * attribute through [setRetryAt]. It starts no coroutines; [run] and [step] suspend in the caller's.
 *
 * A pause cancels the script's coroutine, and that cancellation passes straight through [run], so a paused pass
 * records no failure and starts no cooldown. Only the attempt's own timeout, or a body that returns `false`, leaves a
 * pass unfinished.
 *
 * @param bot The bot making the attempt.
 * @param quest The quest's name, which starts every log line.
 * @param deadline The wall-clock time the attempt ends, read at the start of each pass.
 * @param cooldown How long the quest waits after a recorded failure before it can be picked again.
 * @param setRetryAt Writes the time the quest may be picked again. The scripts' retry attributes are member extensions
 * in their companions, which Kotlin cannot reference, so scripts pass a lambda.
 * @param stage The quest's current stage, for the failure message.
 * @param recordsFailure Whether an unfinished pass records its failure and cooldown. Quests differ here: all skip a
 * quest that completed as its time ran out, and some also skip a dead bot.
 * @param minimumTime The time a pass still gets once the deadline has passed. Zero skips the body. A positive value
 * runs the body at least until it first suspends.
 * @author TheLining
 */
class QuestAttempt(
    private val bot: Bot,
    private val quest: String,
    private val deadline: () -> Long,
    private val cooldown: Duration,
    private val setRetryAt: (Long) -> Unit,
    private val stage: () -> Int,
    private val recordsFailure: () -> Boolean,
    private val minimumTime: Duration = Duration.ZERO
) {

    /**
     * What the attempt is doing now. A failure reports it as "Could not <objective> ...".
     */
    var objective = ""

    /**
     * The last recorded failure, or `null` if none was recorded.
     */
    var failure: String? = null
        private set

    /**
     * Sets [objective] and logs it.
     */
    fun note(objective: String) {
        this.objective = objective
        bot.log("$quest: $objective.")
    }

    /**
     * Notes [label], then tries [action] up to [tries] times, waiting [pause] after each failed try. Gives up as soon
     * as [live] is false before a try.
     *
     * @return Whether [action] succeeded.
     */
    suspend fun step(label: String, tries: Int, pause: Duration = Duration.ZERO, live: () -> Boolean,
                     action: suspend () -> Boolean): Boolean {
        note(label)
        repeat(tries) {
            if (!live()) return false
            if (action()) return true
            if (pause.isPositive()) delay(pause)
        }
        return false
    }

    /**
     * Runs one pass of the quest within the deadline. A pass whose [body] returns `false`, or whose time runs out, is
     * unfinished, and records a failure and cooldown if [recordsFailure] agrees.
     *
     * @return Whether [body] returned `true` in time.
     */
    suspend fun run(body: suspend () -> Boolean): Boolean {
        val remaining = (deadline() - System.currentTimeMillis()).coerceAtLeast(minimumTime.inWholeMilliseconds)
        val finished = withTimeoutOrNull(remaining) { body() } == true
        if (!finished && recordsFailure()) {
            val failure = "Could not $objective at ${bot.position}, quest stage ${stage()}."
            this.failure = failure
            bot.log("$quest: $failure")
            setRetryAt(System.currentTimeMillis() + cooldown.inWholeMilliseconds)
        }
        return finished
    }
}
