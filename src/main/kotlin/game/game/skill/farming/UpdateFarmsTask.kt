package game.skill.farming

import io.luna.game.model.mob.*
import io.luna.game.task.*

/**
 * Task responsible for updating the farms of online players. The task spreads a complete pass over roughly 60 seconds, bringing
 * each player's patches up to date through [GrowthEngine] and sending the varps that changed. Time spent offline is
 * caught up on login.
 *
 * @author hydrozoa
 */
class UpdateFarmsTask(private val players: MobList<Player>) : Task(false, 1) {

    private var nextIndex = 1

    override fun execute() {
        val capacity = players.capacity()
        val batchSize = (capacity + 99) / 100
        val limit = minOf(capacity, nextIndex + batchSize)
        while (nextIndex < limit) {
            players.get(nextIndex++)?.let(Farming::update)
        }
        if (nextIndex >= capacity) nextIndex = 1
    }
}
