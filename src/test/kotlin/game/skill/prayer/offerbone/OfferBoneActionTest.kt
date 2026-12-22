package game.skill.prayer.offerbone

import api.bot.script.InventoryProductionFixtures
import api.predef.*
import api.predef.ext.*
import game.skill.prayer.Bone
import io.luna.game.model.item.Item
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*

/**
 * Verifies what an offering at the Wilderness chaos altar costs and awards.
 *
 * @author cbartram
 */
class OfferBoneActionTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun fixtures() = InventoryProductionFixtures.initialize()
    }

    private val bot = InventoryProductionFixtures.bot()
    private val bone = Bone.DRAGON_BONES

    private fun offering(spared: Boolean) = OfferBoneAction(bot, bone) { spared }.also { bot.actions.submit(it) }

    private fun verifyOfferings(count: Int) =
        verify(bot.prayer, times(count)).addExperience(bone.exp * OfferBoneAction.EXP_MULTIPLIER)

    @Test
    fun sparedBoneStaysAndStillAwardsExperience() {
        InventoryProductionFixtures.inventory(bot, Item(bone.id))
        val action = offering(spared = true)
        repeat(3) { assertFalse(action.run()) }
        assertEquals(1, bot.inventory.computeAmountForId(bone.id))
        verifyOfferings(3)
    }

    @Test
    fun offeringsStopWhenTheBonesRunOut() {
        repeat(2) { InventoryProductionFixtures.inventory(bot, Item(bone.id)) }
        val action = offering(spared = false)
        repeat(2) { assertFalse(action.run()) }
        assertEquals(0, bot.inventory.computeAmountForId(bone.id))
        assertTrue(action.run())
        verifyOfferings(2)
    }

    @Test
    fun noBoneMeansNoExperience() {
        assertTrue(offering(spared = true).run())
        verifyOfferings(0)
    }
}
