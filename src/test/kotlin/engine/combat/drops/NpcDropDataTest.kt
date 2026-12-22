package engine.combat.drops

import io.luna.util.GsonUtils
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * Checks the shipped NPC drop tables.
 *
 * @author cbartram
 */
class NpcDropDataTest {

    companion object {

        private val all: Array<StaticNpcDropTable> by lazy {
            GsonUtils.readAsType(Path.of("data/game/def/npcs/drops.jsonc"), Array<StaticNpcDropTable>::class.java)
        }

        private fun table(npc: Int): StaticNpcDropTable = all.single { npc in it.ids }

        /** The items an NPC drops per kill on average, without the shared gem and rare tables. */
        private fun StaticNpcDropTable.perKill(item: Int): Double = drops.filter { it.id == item }.sumOf { it.rarity }
    }

    @Test
    fun everyNpcHasOneTable() {
        val ids = all.flatMap { it.ids }
        assertEquals(ids.size, ids.toSet().size)
    }

    /**
     * Luna gives ordinary monsters the rare drop table on purpose, which OSRS does not, so that rune items and crystal key
     * halves keep reaching the economy.
     */
    @Test
    fun ordinaryMonstersRollTheGemAndTheRareTable() {
        for (npc in listOf(122, 75, 92, 19, 117)) {
            val table = table(npc)
            assertEquals(5.0 / 128, table.rareChance, "$npc")
            assertTrue(table.gemChance!! in 1.0 / 128..3.0 / 128, "$npc: ${table.gemChance}")
        }
        assertEquals(8.0 / 128, table(50).rareChance, "the King Black Dragon")
        assertEquals(11.0 / 128, table(110).gemChance, "fire giants")
    }

    @Test
    fun everyWhiteKnightAndTrollGeneralHasLoot() {
        for (npc in listOf(19, 1092, 3348, 3349, 3350)) assertTrue(table(npc).drops.size > 30, "$npc")
        assertTrue(table(1096).drops.size > 25, "Stick")
    }

    @Test
    fun skeletonsDropWhatTheyWear() {
        val ironMedHelm = 1137
        val guam = 199
        for (armed in listOf(92, 93)) assertEquals(6.0 / 128, table(armed).perKill(ironMedHelm), 1e-6)
        for (unarmed in listOf(90, 91)) {
            assertEquals(0.0, table(unarmed).perKill(ironMedHelm))
            assertTrue(table(unarmed).perKill(guam) > 0)
        }
    }

    @Test
    fun noMonsterPaysInCoinsAndTradingSticks() {
        for (table in all) assertTrue(table.perKill(995) == 0.0 || table.perKill(6306) == 0.0, table.ids.toString())
    }

    @Test
    fun chancesAreValid() {
        for (table in all) {
            assertTrue(table.drops.all { it.rarity in 0.0..1.0 }, table.ids.toString())
            assertTrue(listOfNotNull(table.gemChance, table.rareChance).all { it > 0.0 && it < 0.2 }, table.ids.toString())
        }
    }
}
