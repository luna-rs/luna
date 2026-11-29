package game.skill.agility

import api.predef.agility
import api.predef.rand
import game.player.Sound
import game.skill.agility.shortcut.ShortcutMoves
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.ExactMovement
import io.luna.game.model.`object`.GameObject

/**
 * The five gaps in the Lighthouse causeway, each with a Jump-across object at either takeoff tile.
 * Jump timings and slip behavior follow Lost City Content's basalt_rocks.rs2.
 *
 * @author lare96
 */
object LighthouseBasalt {

    /**
     * The water and same-side shore reached after slipping at one of the two exposed takeoffs.
     *
     * @author lare96
     */
    private data class Slip(val water: Position, val shore: Position)

    /**
     * A single direction across a gap. Players take one step onto the path after landing.
     *
     * @author lare96
     */
    private data class Jump(val start: Position, val landing: Position, val exit: Position,
                            val xp: Double = 0.0, val slip: Slip? = null)

    private val jumps = mapOf(
        4550 to Jump(Position(2522, 3595), Position(2522, 3597), Position(2522, 3598)),
        4551 to Jump(Position(2522, 3597), Position(2522, 3595), Position(2522, 3594)),
        4552 to Jump(Position(2522, 3600), Position(2522, 3602), Position(2522, 3603), 2.0,
                     Slip(Position(2521, 3600), Position(2521, 3595))),
        4553 to Jump(Position(2522, 3602), Position(2522, 3600), Position(2522, 3599), 2.0),
        4554 to Jump(Position(2518, 3611), Position(2516, 3611), Position(2515, 3611)),
        4555 to Jump(Position(2516, 3611), Position(2518, 3611), Position(2518, 3610)),
        4556 to Jump(Position(2514, 3613), Position(2514, 3615), Position(2514, 3616), 2.0),
        4557 to Jump(Position(2514, 3615), Position(2514, 3613), Position(2514, 3612), 2.0,
                     Slip(Position(2515, 3615), Position(2515, 3619))),
        4558 to Jump(Position(2514, 3617), Position(2514, 3619), Position(2514, 3620)),
        4559 to Jump(Position(2514, 3619), Position(2514, 3617), Position(2514, 3616))
    )

    val ids: Set<Int> = jumps.keys

    /**
     * Walks onto the clicked takeoff before jumping from it. The cache stores the objects a plane above the path.
     */
    fun cross(player: Player, rock: GameObject) {
        val jump = jumps[rock.id] ?: return
        if (rock.position != jump.start.translate(0, 0, 1) || player.z != jump.start.z ||
            !ShortcutMoves.ready(player) || player.position.computeLongestDistance(jump.start) > AgilityApproach.RADIUS)
            return

        val begin = begin@ {
            if (!ShortcutMoves.ready(player) || player.position != jump.start || rock.state != EntityState.ACTIVE)
                return@begin
            val slip = jump.slip
            val action = if (slip != null && !ShortcutMoves.keepsFooting(player.agility.level, 5, 255)) {
                fall(player, jump, slip)
            } else {
                land(player, jump)
            }
            player.submitAction(action)
        }
        if (player.position == jump.start) begin() else player.submitAction(AgilityApproach(player, jump.start, begin))
    }

    private fun land(player: Player, jump: Jump): AgilityAction {
        val steps = listOf(
            AgilityStep(jump.landing, 3, moveStart = 47, moveEnd = 59,
                        sounds = listOf(AgilitySound(Sound.JUMP_NO_LAND, tick = 1)),
                        begin = { player.animation(Animation(769, 19, Animation.AnimationPriority.NORMAL)) }),
            // Send the landed tile before sending the next walk update.
            AgilityStep(jump.landing, 1, jump = true),
            AgilityStep(jump.exit, 1, walkingAnimation = AgilityWalk.NORMAL)
        )
        return AgilityAction(player, steps, null, valid = { ShortcutMoves.active(player) }).also {
            it.onSuccess = { if (jump.xp > 0) player.agility.addExperience(jump.xp) }
        }
    }

    private fun fall(player: Player, jump: Jump, slip: Slip): AgilityAction {
        val steps = listOf(
            AgilityStep(slip.water, 2, jump = true, begin = {
                player.animation(Animation(770, 10, Animation.AnimationPriority.NORMAL))
                // The fall is sideways while the player faces the gap.
                player.exactMove(ExactMovement(player.lastRegion, jump.start, slip.water, 33, 53,
                    Direction.between(jump.start, jump.landing)))
            }, sounds = listOf(AgilitySound(Sound.JUMP_NO_LAND))),
            AgilityStep(slip.water, 1, jump = true, walkingAnimation = AgilityWalk.SWIM.walk,
                        sounds = listOf(AgilitySound(Sound.POOL_PLOP)), begin = {
                LocalGraphic(player.context, ShortcutMoves.SPLASH, 0, 3, slip.water, ChunkUpdatableView.globalView())
                    .display()
            }),
            AgilityStep(slip.shore, slip.water.computeLongestDistance(slip.shore), walkingAnimation = AgilityWalk.SWIM.walk)
        )
        return AgilityAction(player, steps, "You slip on the slimy causeway.",
                             endMessage = "The tide sweeps you back to shore.",
                             valid = { ShortcutMoves.active(player) }).also {
            it.onSuccess = {
                player.damage(rand(1, 10))
                player.agility.addExperience(0.5)
            }
        }
    }
}
