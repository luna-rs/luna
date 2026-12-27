package game.content.fenkenstrain

import game.content.fenkenstrain.Fenkenstrain as Q
import api.predef.ext.scheduleOnce
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * The gardener's second client form accompanies the player to Ed's grave.
 *
 * @author lare96
 */
internal class GardenerGuide private constructor(val owner: Player) : Npc(owner.context, 1666, owner.position) {
    private var remaining = 250

    private fun guide() {
        if (state != EntityState.ACTIVE) return
        val here = owner.position
        if (owner.state != EntityState.ACTIVE || !owner.isAlive || Q.stage(owner) != Q.PARTS ||
            !here.isWithinDistance(Position(3551, 3561), 155) || --remaining == 0 || here.isWithinDistance(grave, 3)) {
            world.npcs.remove(this)
            if (owner.state == EntityState.ACTIVE) Q.clear(owner, Q.DIRECTIONS)
            if (here.isWithinDistance(grave, 3)) owner.sendMessage("The gardener points at Ed Lestwit's grave.")
            return
        }
        if (remaining % 8 == 0) {
            val vertical = if (here.y > grave.y) "south" else "north"
            val horizontal = if (here.x > grave.x) "west" else "east"
            owner.sendMessage("The gardener points " + when {
                kotlin.math.abs(here.x - grave.x) < 3 -> vertical
                kotlin.math.abs(here.y - grave.y) < 3 -> horizontal
                else -> "$vertical-$horizontal"
            } + ".")
        }
        world.scheduleOnce(1) { guide() }
    }

    companion object {
        val grave = Position(3608, 3491)

        fun start(player: Player) {
            if (Q.has(player, Q.DIRECTIONS)) return
            val ghost = GardenerGuide(player)
            if (player.world.npcs.add(ghost)) {
                Q.mark(player, Q.DIRECTIONS)
                ghost.navigator.follow(player)
                ghost.guide()
            }
        }
    }
}
