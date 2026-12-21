// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.monksFriend

import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.ObjectDirection

/**
 * The secret cave's shared, proximity-revealed ladder. Anyone can discover the cave.
 *
 * @author lare96
 */
object MonksFriendCave {
    const val LADDER_DOWN = 1765
    const val LADDER_UP = 1755
    val entrance = Position(2561, 3222)
    val exit = Position(2561, 9622)

    internal fun reveal(player: Player) {
        val world = player.world
        if (world.locator.findObjectsOnTile(entrance) { it.id == LADDER_DOWN }.isNotEmpty()) return
        val ladder = world.addObject(LADDER_DOWN, entrance, direction = ObjectDirection.NORTH)
        if (ladder.state != EntityState.ACTIVE) return
        player.sendMessage("A ladder mysteriously appears.")
        world.scheduleOnce(200) {
            if (ladder.state == EntityState.ACTIVE) world.removeObject(ladder)
        }
    }
}
