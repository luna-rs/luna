package api.bot.inventory

import api.bot.script.BotScript
import com.google.gson.JsonObject
import io.luna.game.model.item.Inventory
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * What a production script does with the rest of its session once its stock runs out: hand it to one follow-up stage,
 * such as identified herbs going on to unfinished potions, or arrow shafts to headless arrows.
 *
 * The script records verified progress with [track], and calls [queue] where its stock runs out (an empty bank batch, a
 * resumed session with no input left). [queue] checks that the session may queue work outside a BotAim plan, has
 * produced something, has not already tried, is neither paused nor terminated, has retries left and is safe. It then
 * charges the elapsed time and offers what is left to the script's successor. The attempt is spent before the successor
 * is built, so a successor of `null` still ends the chance to continue.
 *
 * Which successor, and whether to take it, is the script's to say. The two flags are saved under the scripts' existing
 * `produced` and `continued` fields ([State], [load], [save]).
 *
 * @param bot The bot whose script stack receives the successor.
 * @param session The production script's lifecycle; [api.bot.script.InventoryBotScript.productionContinuation] binds it.
 * @author TheLining
 */
class ProductionContinuation(private val bot: Bot, private val session: Session) {

    /**
     * The production script's lifecycle, as [queue] reads it.
     */
    interface Session {

        /**
         * @return Whether the session may queue work outside a BotAim production plan.
         */
        fun allowsIndependentContinuation(): Boolean

        fun isPaused(): Boolean

        fun isTerminated(): Boolean

        fun productionRetriesExhausted(): Boolean

        fun isActionSafe(): Boolean

        /**
         * Charges the time worked so far and returns the session budget left.
         */
        fun remainingDuration(): Duration
    }

    /**
     * The continuation flags a production script's snapshot data saves.
     */
    interface State {
        var produced: Boolean
        var continued: Boolean
    }

    /**
     * Whether a production interaction has consumed an input or made an output.
     */
    var produced = false
        private set

    /**
     * Whether the one continuation attempt has been spent.
     */
    var continued = false
        private set

    /**
     * Runs one production interaction and records progress if it left fewer of [inputId] or more of [outputId], even
     * when the interaction is interrupted.
     */
    inline fun <T> track(inventory: Inventory, inputId: Int, outputId: Int, production: () -> T): T {
        val inputBefore = inventory.computeAmountForId(inputId)
        val outputBefore = inventory.computeAmountForId(outputId)
        try {
            return production()
        } finally {
            if (inventory.computeAmountForId(inputId) < inputBefore ||
                inventory.computeAmountForId(outputId) > outputBefore) recordProgress()
        }
    }

    /**
     * Records verified production progress.
     */
    fun recordProgress() {
        produced = true
    }

    /**
     * Queues the script's successor once, given the session's remaining budget, if every check passes.
     *
     * @param successor Builds the follow-up stage for the remaining budget, or returns `null` for none.
     */
    fun queue(successor: (remaining: Duration) -> BotScript?) {
        if (!session.allowsIndependentContinuation()) return
        if (!produced || continued || session.isPaused() || session.isTerminated() ||
            session.productionRetriesExhausted() || !session.isActionSafe()) return
        val remaining = session.remainingDuration()
        if (remaining <= Duration.ZERO) return
        continued = true
        successor(remaining)?.let { bot.scriptStack.softPushHead(it) }
    }

    /**
     * Takes back the flags a resumed script saved.
     */
    fun restore(state: State) {
        produced = state.produced
        continued = state.continued
    }

    /**
     * Writes the flags into a snapshot.
     */
    fun capture(state: State) {
        state.produced = produced
        state.continued = continued
    }

    companion object {

        /**
         * Reads the saved flags. Sessions saved without them have neither.
         */
        fun load(data: JsonObject, state: State) {
            state.produced = data.get("produced")?.asBoolean ?: false
            state.continued = data.get("continued")?.asBoolean ?: false
        }

        /**
         * Writes the flags under their existing field names.
         */
        fun save(state: State, data: JsonObject) {
            data.addProperty("produced", state.produced)
            data.addProperty("continued", state.continued)
        }
    }
}
