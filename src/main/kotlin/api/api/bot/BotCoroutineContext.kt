package api.bot

import io.luna.game.model.mob.bot.Bot
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Marks a coroutine as running a script for [bot], so shared waits can check that bot's own state.
 */
class BotCoroutineContext(val bot: Bot) : AbstractCoroutineContextElement(Key) {

    /**
     * The key for [BotCoroutineContext].
     */
    companion object Key : CoroutineContext.Key<BotCoroutineContext>

    /**
     * Whether every command the bot sent has been handled. A click waits in the input queue until the next
     * input phase and a path search may still be running, so state read before then can be stale.
     */
    fun isSettled(): Boolean = !bot.botClient.hasPendingSimulatedInput() && bot.navigator.currentPending == null
}
