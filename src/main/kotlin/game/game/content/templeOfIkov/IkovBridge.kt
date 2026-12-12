package game.content.templeOfIkov

import com.google.common.collect.ImmutableSet
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.controller.PlayerAreaListener

/**
 * Resolves the weight of anyone stepping onto the Temple of Ikov's lava bridge.
 *
 * @author lare96
 */
object IkovBridge : PlayerAreaListener() {
    override fun computeLocatables(): ImmutableSet<Locatable> = ImmutableSet.of(Area.of(2648, 9828, 2650, 9829))

    override fun enter(player: Player) {}

    override fun exit(player: Player) {}

    override fun stopsRunningOn(player: Player, position: Position): Boolean = inside(position)

    override fun process(player: Player) {
        if (!player.isAlive || player.isLocked) return
        val fromWest = player.x == 2648 || player.x == 2649 && player.walkingDirection.translateX > 0
        if (player.weight < 0) {
            val otherBank = Position(if (fromWest) 2651 else 2647, player.y)
            Entrances.sequence(player, { Entrances.slide(player, otherBank, 0, 30) })
        } else {
            Entrances.sequence(player, {
                player.sendMessage("The bridge gives way under your weight!")
                player.playSound(Sound.LAVA_BRIDGE)
                Entrances.slide(player, Position(2649, 9827), 14, 26, animation = 764)
            }, {
                player.speak("Ow! Hot! Hot!")
                player.move(Position(2648, 9826))
                player.damage(20)
                player.sendMessage("Good thing that lava was shallow!")
            })
        }
    }
}
