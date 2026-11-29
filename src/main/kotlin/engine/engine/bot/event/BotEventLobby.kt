package engine.bot.event

import io.luna.game.model.mob.Player

/**
 * Holds a shared activity's next match while its event roster gathers.
 *
 * @author lare96
 */
internal class BotEventLobby(
    val arrived: (Player) -> Boolean = { true },
    private val reset: () -> Unit
) {
    var waitingForRoster = false
        private set

    fun prepare() {
        waitingForRoster = true
        try {
            reset()
        } catch (error: RuntimeException) {
            release()
            throw error
        }
    }

    fun release() {
        waitingForRoster = false
    }
}
