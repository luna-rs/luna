package game.obj.entrances

import engine.controllers.MultiCombatAreaListener
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Checks the places around Scurrius' lair.
 *
 * @author cbartram
 */
class ScurriusLairTest {

    @Test
    fun barsLeadInAndWaterLeadsOut() {
        assertTrue(ScurriusLair.AREA.contains(ScurriusLair.INSIDE))
        assertFalse(ScurriusLair.AREA.contains(ScurriusLair.OUTSIDE))
    }

    @Test
    fun wholeLairIsMultiCombat() {
        val areas = MultiCombatAreaListener.computeLocatables().filterIsInstance<Area>()
        for (corner in listOf(Position(3290, 9858), Position(3290, 9877), Position(3307, 9858), Position(3307, 9877))) {
            assertTrue(areas.any { it.contains(corner) }, "$corner")
        }
    }

    @Test
    fun peekingCountsPlayers() {
        assertEquals("You peek through the bars. Nobody is inside.", ScurriusLair.peekMessage(0))
        assertEquals("You peek through the bars and see 1 adventurer inside.", ScurriusLair.peekMessage(1))
        assertEquals("You peek through the bars and see 2 adventurers inside.", ScurriusLair.peekMessage(2))
    }
}
