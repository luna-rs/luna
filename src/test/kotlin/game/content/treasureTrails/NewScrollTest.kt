package game.content.treasureTrails

import api.bot.script.InventoryProductionFixtures
import game.skill.thieving.pickpocketNpc.ThievingNpcType
import io.luna.game.model.item.Item
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Checks the clue scrolls that pickpocketing can give.
 *
 * @author cbartram
 */
class NewScrollTest {

    companion object {

        @JvmStatic
        @BeforeAll
        fun setUp() = InventoryProductionFixtures.initialize()
    }

    @Test
    fun aNewScrollIsOfTheAskedTier() {
        val bot = InventoryProductionFixtures.bot()
        for (tier in TrailTier.entries) {
            val scroll = TreasureTrails.newScroll(bot, tier) { 0 }!!
            assertEquals(tier, TrailClues.byId.getValue(scroll.id).tier)
        }
    }

    @Test
    fun aPlayerWithATrailGetsNoOther() {
        val bot = InventoryProductionFixtures.bot()
        val scroll = TreasureTrails.newScroll(bot, TrailTier.EASY) { 0 }!!
        InventoryProductionFixtures.bank(bot, Item(scroll.id))
        assertNull(TreasureTrails.newScroll(bot, TrailTier.HARD) { 0 })
    }

    @Test
    fun onlyTheNpcsOfTheWikiCarryClues() {
        val clues = ThievingNpcType.entries.filter { it.clue != null }.associate { it to it.clue!!.tier }
        assertEquals(mapOf(ThievingNpcType.PALADIN to TrailTier.HARD, ThievingNpcType.GNOME to TrailTier.MEDIUM,
                           ThievingNpcType.FEMALE_HAM_MEMBER to TrailTier.EASY,
                           ThievingNpcType.MALE_HAM_MEMBER to TrailTier.EASY), clues)
    }
}
