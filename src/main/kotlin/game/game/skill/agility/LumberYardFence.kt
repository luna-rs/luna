package game.skill.agility

import io.luna.game.action.DeathInterruptible
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject

/**
 * The broken Lumber Yard fence is a public crossing in both directions.
 *
 * @author lare96
 */
object LumberYardFence {
    const val ID = 2618
    val tile = Position(3305, 3493)
    val south = tile.translate(0, -1)
    val north = tile.translate(0, 1)

    fun action(player: Player, fence: GameObject): AgilityAction? {
        if (fence.position != tile || player.isLocked || !player.isAlive) return null
        val entering = player.y < tile.y
        val start = if (entering) south else north
        val end = if (entering) north else south
        return object : AgilityAction(player, listOf(AgilityStep(start, 1),
            AgilityStep(end, 2, moveEnd = 60)), null,
            valid = { player.state == EntityState.ACTIVE && player.isAlive }), DeathInterruptible {}
    }
}
