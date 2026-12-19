package game.skill.runecrafting.craftRune

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CraftableRuneTest {

    @Test
    fun `all runes increase output at each configured threshold`() {
        for (rune in CraftableRune.entries) {
            assertEquals(1, rune.outputMultiplier(rune.multiplier - 1), rune.name)
            for (threshold in rune.multiplier..99 step rune.multiplier) {
                val expected = 1 + threshold / rune.multiplier
                assertEquals(expected - 1, rune.outputMultiplier(threshold - 1), rune.name)
                assertEquals(expected, rune.outputMultiplier(threshold), rune.name)
            }
        }
    }

    @Test
    fun `level 50 fire runecrafting doubles essence output`() {
        assertEquals(2, CraftableRune.FIRE.outputMultiplier(50))
    }
}
