package api.bot.action

import api.bot.script.InventoryProductionFixtures
import api.predef.SKILL_RUNECRAFTING
import api.predef.ext.canUseWantedItem
import game.skill.runecrafting.enterAltar.Altar
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Checks that bots only treat a tiara as usable once they can craft its altar's rune.
 *
 * @author cbartram
 */
class TiaraWantedItemTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initialize()
        }
    }

    @Test
    fun tiaraIsUsableFromItsRuneLevel() {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.skill(SKILL_RUNECRAFTING).staticLevel).thenReturn(14)
        assertTrue(bot.canUseWantedItem(Altar.AIR.tiara))
        assertTrue(bot.canUseWantedItem(Altar.FIRE.tiara))
        assertFalse(bot.canUseWantedItem(Altar.BODY.tiara))
        assertFalse(bot.canUseWantedItem(Altar.NATURE.tiara))
    }
}
