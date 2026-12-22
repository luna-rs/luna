package game.obj.crossings

import api.bot.script.InventoryProductionFixtures
import api.predef.ext.*
import game.npc.spawn.shantayPass.ShantayPass
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Checks which way a click leads through the crossings of the imported areas, and what they ask for.
 *
 * @author cbartram
 */
class AreaCrossingTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun load() = InventoryProductionFixtures.initialize()
    }

    @Test
    fun clicksLeadFromTheNearerEndToTheOther() {
        val gates = AreaCrossing.PRIFDDINAS_GATES
        assertEquals(Position(2239, 3269) to Position(2239, 3272), gates.nearest(Position(2239, 3267)))
        assertEquals(Position(2239, 3272) to Position(2239, 3269), gates.nearest(Position(2239, 3273)))
        assertNull(gates.nearest(Position(2239, 3269, 1)))
        assertNull(gates.nearest(Position(2239, 3300)))
    }

    @Test
    fun endsOfEveryLaneAreWithinReachOfTheirObjects() {
        for (crossing in AreaCrossing.values()) {
            for (lane in crossing.lanes) {
                assertEquals(lane.outside to lane.inside, crossing.nearest(lane.outside), "$crossing")
                assertEquals(lane.inside to lane.outside, crossing.nearest(lane.inside), "$crossing")
            }
        }
    }

    @Test
    fun shantayPassIsUsedUpOnTheWayIntoTheDesertOnly() {
        val player = InventoryProductionFixtures.bot()
        val rule = AreaCrossing.UNKAH_PASSES.rule
        assertFalse(rule.admit(player, true))
        assertTrue(rule.admit(player, false))
        player.inventory.add(Item(ShantayPass.PASS))
        assertTrue(rule.admit(player, false))
        assertTrue(player.inventory.contains(ShantayPass.PASS))
        assertTrue(rule.admit(player, true))
        assertFalse(player.inventory.contains(ShantayPass.PASS))
        player.inventory.add(Item(995, 9))
        assertTrue(rule.admit(player, true))
        assertEquals(4, player.inventory.computeAmountForId(995))
        assertFalse(rule.admit(player, true))
        assertEquals(4, player.inventory.computeAmountForId(995))
    }
}
