package game.obj.crossings

import game.skill.agility.AgilityAction
import game.skill.agility.AgilityStep
import game.skill.agility.AgilityWalk
import game.skill.agility.shortcut.ShortcutMoves
import io.luna.game.model.Position
import io.luna.game.model.mob.Player

/**
 * How a player gets from one end of an [AreaCrossing] to the other.
 *
 * @author cbartram
 */
internal enum class CrossingMove(val start: (Player, Position, Position) -> AgilityAction) {

    /**
     * Walks straight through, whatever stands in the way.
     */
    WALK({ plr, from, to -> steps(plr, AgilityStep(to, from.computeLongestDistance(to), AgilityWalk.NORMAL)) }),

    /**
     * Balances along a line.
     */
    BALANCE({ plr, from, to ->
        steps(plr, AgilityStep(to, from.computeLongestDistance(to), AgilityWalk.BALANCE.walk))
    }),

    /**
     * Climbs across rocks.
     */
    ROCKS({ plr, from, to -> ShortcutMoves.climbRocks(plr, from, to) }),

    /**
     * Climbs over rubble.
     */
    RUBBLE({ plr, _, to -> ShortcutMoves.climbOverWall(plr, to) }),

    /**
     * Jumps over a gap.
     */
    JUMP({ plr, _, to -> steps(plr, jump(to)) }),

    /**
     * Crawls through a hole or a tunnel.
     */
    CRAWL({ plr, from, to -> ShortcutMoves.underWall(plr, from, to) }),

    /**
     * Climbs to another floor.
     */
    CLIMB({ plr, from, to ->
        val animation = if (to.z > from.z) ShortcutMoves.REACH_FOR_LADDER else ShortcutMoves.CLIMB_DOWN
        steps(plr, AgilityStep(to, 2, animation = animation, jump = true))
    }),

    /**
     * Steps over a gangplank between a dock and a deck.
     */
    BOARD({ plr, _, to -> steps(plr, AgilityStep(to, 1, jump = true)) }),

    /**
     * Jumps from stone to stone, two tiles at a time.
     */
    STONES({ plr, from, to ->
        val dx = Integer.signum(to.x - from.x) * 2
        val dy = Integer.signum(to.y - from.y) * 2
        val jumps = from.computeLongestDistance(to) / 2
        steps(plr, *Array(jumps) { jump(from.translate(dx * (it + 1), dy * (it + 1))) })
    })
}

/**
 * One jump that leaves the ground after a crouch.
 */
private fun jump(to: Position) =
    AgilityStep(to, 2, animation = ShortcutMoves.SPOT_JUMP, moveStart = 10, moveEnd = 38)

private fun steps(plr: Player, vararg steps: AgilityStep) =
    AgilityAction(plr, steps.toList(), null, valid = { ShortcutMoves.active(plr) })
