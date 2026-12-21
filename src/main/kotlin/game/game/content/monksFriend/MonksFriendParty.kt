// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.monksFriend

import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import engine.obj.LadderDestination
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType

/**
 * The monks' birthday celebration with dancing and temporary, empty balloons.
 *
 * @author lare96
 */
object MonksFriendParty {
    private val floor = ((2603..2610).flatMap { x -> (3207..3211).map { y -> Position(x, y) } } +
        (2605..2607).flatMap { x -> (3212..3218).map { y -> Position(x, y) } }).distinct()
    val balloons = 115..122

    internal fun celebrate(player: Player, omad: Npc) {
        val world = player.world
        player.animation(Animation(866))
        player.speak("Woop!")
        omad.animation(Animation(866))
        omad.speak("Party!")
        world.locator.findNpcs(omad.position, 5) { it.id == MonksFriend.MONK && it.isAlive }.forEach {
            it.animation(Animation(866))
            it.speak("Let's dance!")
        }
        floor.shuffled().asSequence().filter { position ->
            LadderDestination.canLand(position) && world.objects.findAll(position).noneMatch { it.objectType == ObjectType.DEFAULT }
        }.take(12).forEach { position ->
            val balloon = GameObject.createDynamic(player.context, balloons.random(), position, ObjectType.DEFAULT,
                ObjectDirection.values().random(), ChunkUpdatableView.globalView())
            if (world.addObject(balloon)) world.scheduleOnce(200) {
                if (balloon.state == EntityState.ACTIVE) world.removeObject(balloon)
            }
        }
    }

    internal fun burst(player: Player, balloon: GameObject) {
        if (balloon.position !in floor || balloon.state != EntityState.ACTIVE) return
        if (player.world.removeObject(balloon)) {
            player.animation(Animation(794))
            LocalGraphic(player.context, 92, 0, 0, balloon.position, ChunkUpdatableView.globalView()).display()
        }
    }
}
