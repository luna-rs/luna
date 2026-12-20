package api.bot.webwalk

import api.bot.webwalk.generate.PaterdomusCrossingSpec
import api.bot.webwalk.generate.WebWalkCrossingGenerator
import api.bot.webwalk.generate.WebWalkDoorGenerator
import api.bot.webwalk.model.EdgeType
import api.bot.webwalk.model.Requirements
import api.bot.webwalk.plan.BotConditions
import api.bot.webwalk.walk.crossing.ConditionalDoorCrossing
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * Checks that the Paterdomus members fence and temple doors generate usable native crossings.
 *
 * The door placements come from the 377 cache in `data/game/cache`. CI requires it. Local runs skip this check if the
 * cache is incomplete.
 *
 * @author lare96
 */
class PaterdomusGateTest {

    @Test
    fun membersFenceAndTempleGenerateEdgesAtEveryCachedPlacement() {
        val directory = Path.of("data/game/world/doors")
        val gateIds = setOf(1598, 1599)
        val templeIds = setOf(3489, 3490)
        val closedIds = gateIds + templeIds
        val doors = WebWalkDoorGenerator.readDoors(directory).filter { it.closed in closedIds }.associateBy { it.closed }
        assertEquals(gateIds, doors.keys)
        assertEquals(1552, doors.getValue(1598).open)
        assertEquals(1556, doors.getValue(1599).open)
        doors.values.forEach {
            assertEquals(it.closed == 1598, it.left)
            assertEquals(EdgeType.GATE, it.type)
            assertEquals(WebWalkDoorGenerator.Swing.GATE, it.swing)
        }

        TestCache.require377()
        val table = WebWalkDoorGenerator.loadMap()
        val placements = table.objectSet.filter { it.objectId in closedIds }
        assertEquals(closedIds, placements.map { it.objectId }.toSet())
        val ids = WebWalkDoorGenerator.readClosedIds(directory).filterKeys { it in gateIds }
        val (gates, report) = WebWalkDoorGenerator.generate(table, ids)
        val temple = WebWalkCrossingGenerator.generate(table, listOf(PaterdomusCrossingSpec.TEMPLE_DOORS))
        assertTrue(temple.report.skipped.isEmpty(), temple.report.skipped.joinToString("\n"))
        val crossings = gates + temple.obstacles
        assertEquals(placements.size, crossings.size, report.skipped.joinToString("\n"))
        for (placement in placements) {
            val crossing = crossings.single { it.objectId == placement.objectId && it.pos == placement.position }
            if (placement.objectId in gateIds) {
                assertEquals(EdgeType.GATE, crossing.type)
            } else {
                assertEquals(EdgeType.CROSSING, crossing.type)
                assertEquals(ConditionalDoorCrossing.ID, crossing.handler)
                assertEquals(Requirements(flags = setOf(BotConditions.PATERDOMUS_TEMPLE_ENTRY)), crossing.requirements)
                assertEquals(Requirements.NONE, crossing.reverseRequirements)
            }
            assertEquals(placement.position.z, crossing.from.z)
            assertEquals(crossing.from.z, crossing.to.z)
            assertEquals(1, crossing.from.computeLongestDistance(crossing.to))
            assertTrue(crossing.from.x == crossing.to.x || crossing.from.y == crossing.to.y)
        }
    }
}
