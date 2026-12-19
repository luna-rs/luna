package api.bot.webwalk.plan

import api.bot.webwalk.model.EdgeType
import io.luna.game.model.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Pins how a plan reads in a bot's log.
 *
 * The bot dashboard draws the route of a bot from that line: `legsIn` in `src/main/resources/dashboard/route.js` has to
 * be changed along with it.
 *
 * @author cbartram
 */
class WebWalkPlanTest {

    private fun leg(type: EdgeType, from: Position, to: Position) = PlanLeg(type, from, to, 1.0)

    @Test fun planNamesTheEndOfEachLeg() {
        val start = Position(2600, 3330)
        val door = Position(2611, 3324)
        val inside = Position(2610, 3324)
        val upstairs = Position(2610, 3324, 1)
        val plan = WebWalkPlan(listOf(leg(EdgeType.WALK, start, door), leg(EdgeType.DOOR, door, inside),
            leg(EdgeType.STAIR, inside, upstairs)), 45.04)

        val cost = "%.1f".format(45.0)
        assertEquals("WebWalkPlan(cost=$cost, legs=WALK(2611,3324,0) > DOOR(2610,3324,0) > STAIR(2610,3324,1))",
            plan.toString())
    }

    @Test fun planWithoutLegsIsEmpty() {
        assertEquals("WebWalkPlan(cost=${"%.1f".format(0.0)}, legs=)", WebWalkPlan(emptyList(), 0.0).toString())
    }
}
