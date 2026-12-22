package api.bot.webwalk.walk

import api.bot.webwalk.model.BankDefinition
import api.bot.webwalk.model.BankLink
import api.bot.webwalk.model.EdgeAction
import api.bot.webwalk.model.EdgeType
import api.bot.webwalk.model.NodeKind
import api.bot.webwalk.model.Requirements
import api.bot.webwalk.model.WebWalkEdge
import api.bot.webwalk.model.WebWalkGraph
import api.bot.webwalk.model.WebWalkNode
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.plan.CapabilitySnapshot
import api.bot.webwalk.plan.StraightLineWalkEstimator
import api.bot.webwalk.plan.WebWalkPlanner
import io.luna.game.model.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

/**
 * Checks that a bot takes the fare back along to an island that only a ferry leaves.
 *
 * @author cbartram
 */
class TripPlannerFareTest {

    private val town = Position(3200, 3200)
    private val pier = Position(3210, 3200)
    private val dock = Position(2400, 3700)
    private val island = Position(2410, 3700)

    private fun planner(fareBack: Int): TripPlanner {
        fun node(id: String, position: Position) = WebWalkNode(id, position, NodeKind.WAYPOINT, wildernessLevel = 0)
        fun ferry(from: String, to: String, fare: Int) = WebWalkEdge(from, to, EdgeType.CROSSING, 12,
            Requirements(coins = fare), EdgeAction(handler = "ferry"))
        val bank = BankDefinition("town", Position(3199, 3200), town, listOf(BankLink("town", 0)))
        val graph = WebWalkGraph(
            listOf(node("town", town), node("pier", pier), node("dock", dock), node("island", island)),
            listOf(WebWalkEdge("town", "pier", EdgeType.WALK, 5), WebWalkEdge("pier", "town", EdgeType.WALK, 5),
                WebWalkEdge("dock", "island", EdgeType.WALK, 5), WebWalkEdge("island", "dock", EdgeType.WALK, 5),
                ferry("pier", "dock", 50), ferry("dock", "pier", fareBack)),
            emptyList(), emptyList(), listOf(bank))
        return TripPlanner(WebWalkPlanner(graph, StraightLineWalkEstimator), graph.banks)
    }

    private fun trip(carried: Int, banked: Int, fareBack: Int = 50): TripPlan {
        fun coins(amount: Int) = if (amount == 0) emptyMap() else mapOf(CapabilitySnapshot.COINS to amount)
        val tiers = if (banked == 0) emptyMap() else
            mapOf(BankAccess.ALL to CapabilitySnapshot(items = coins(carried + banked)))
        val view = BankView(coins(carried), freeSlots = 10, bank = coins(banked), stackable = setOf(CapabilitySnapshot.COINS))
        return planner(fareBack).plan(pier, island, CapabilitySnapshot(items = coins(carried)), tiers, view)
    }

    @Test
    fun aBotShortOfTheFareBackGoesByItsBank() {
        val trip = assertInstanceOf(TripPlan.ViaBank::class.java, trip(carried = 60, banked = 1_000))
        assertEquals(mapOf(CapabilitySnapshot.COINS to 40), trip.withdrawal.associate { it.id to it.amount })
    }

    @Test
    fun aBotWithBothFaresGoesStraight() {
        assertInstanceOf(TripPlan.Direct::class.java, trip(carried = 100, banked = 1_000))
    }

    @Test
    fun aFreeWayBackNeedsNoFare() {
        assertInstanceOf(TripPlan.Direct::class.java, trip(carried = 60, banked = 1_000, fareBack = 0))
    }

    @Test
    fun aBankThatCannotHelpDoesNotStopTheTrip() {
        assertInstanceOf(TripPlan.Direct::class.java, trip(carried = 60, banked = 0))
        assertInstanceOf(TripPlan.Direct::class.java, trip(carried = 60, banked = 20))
    }
}
