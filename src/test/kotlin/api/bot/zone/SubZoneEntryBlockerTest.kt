package api.bot.zone

import api.bot.action.BotPyramidTravel
import api.bot.script.InventoryProductionFixtures
import api.predef.agility
import api.predef.hitpoints
import game.npc.spawn.shantayPass.ShantayPass
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import java.util.EnumSet

/**
 * Checks what keeps bots away from zones that the web cannot lead them to.
 *
 * @author cbartram
 */
class SubZoneEntryBlockerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() = InventoryProductionFixtures.initialize()
    }

    private fun bot(zone: SubZone, agility: Int = 1): Bot = InventoryProductionFixtures.bot().also {
        doReturn(EnumSet.of(zone)).`when`(it).subZones
        `when`(it.position).thenReturn(Position(3222, 3218))
        val agilitySkill = it.agility
        val hitpointsSkill = it.hitpoints
        `when`(agilitySkill.level).thenReturn(agility)
        `when`(hitpointsSkill.level).thenReturn(99)
        `when`(hitpointsSkill.staticLevel).thenReturn(99)
    }

    @Test
    fun yanilleDruidsNeedTheMonkeyBars() {
        val druids = SubZone.YANILLE_DUNGEON_CHAOS_DRUIDS
        assertNotNull(druids.entryBlocker(bot(SubZone.HOME, agility = 56)))
        assertNull(druids.entryBlocker(bot(SubZone.HOME, agility = 57)))
        assertNull(druids.entryBlocker(bot(druids)))
    }

    @Test
    fun melzarsMazeIsClosedFromOutside() {
        assertNotNull(SubZone.RIMMINGTON_RATS.entryBlocker(bot(SubZone.HOME)))
    }

    @Test
    fun onlyBotsOutsideTheDesertNeedAPassForIt() {
        assertTrue(BotPyramidTravel.leadsThroughPass(bot(SubZone.HOME), SubZone.UZER_JACKALS))
        assertTrue(BotPyramidTravel.leadsThroughPass(bot(SubZone.HOME), SubZone.AGILITY_PYRAMID))
        assertFalse(BotPyramidTravel.leadsThroughPass(bot(SubZone.UZER_JACKALS), SubZone.AGILITY_PYRAMID))
        assertFalse(BotPyramidTravel.leadsThroughPass(bot(SubZone.HOME), SubZone.VARROCK_SEWERS))
        val between = bot(SubZone.HOME)
        `when`(between.position).thenReturn(Position(3304, 3115))
        assertFalse(BotPyramidTravel.leadsThroughPass(between, SubZone.UZER_JACKALS))
        `when`(between.position).thenReturn(Position(3304, 3118))
        assertTrue(BotPyramidTravel.leadsThroughPass(between, SubZone.UZER_JACKALS))
    }

    @Test
    fun aPassOrItsPriceIsEnoughToSupplyOne() {
        val bot = bot(SubZone.HOME)
        InventoryProductionFixtures.inventory(bot)
        assertFalse(BotPyramidTravel.canSupplyPass(bot))
        InventoryProductionFixtures.bank(bot, Item(995, BotPyramidTravel.PASS_BUDGET))
        assertTrue(BotPyramidTravel.canSupplyPass(bot))
        InventoryProductionFixtures.bank(bot, Item(ShantayPass.PASS))
        assertTrue(BotPyramidTravel.canSupplyPass(bot))
    }
}
