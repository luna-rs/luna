package api.bot.action

import api.bot.script.InventoryProductionFixtures
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class RangedLoadoutSupplyTest {
    companion object {
        @JvmStatic @BeforeAll fun definitions() = InventoryProductionFixtures.initializeCombat()
    }

    private fun bot(vararg stock: Item): Bot = InventoryProductionFixtures.bot().also { bot ->
        `when`(bot.spellbook).thenReturn(Spellbook.REGULAR)
        `when`(bot.username).thenReturn("Ranged fixture")
        for (id in (0..6).toList() + Skill.AGILITY) {
            val skill = mock(Skill::class.java)
            `when`(skill.level).thenReturn(99)
            `when`(skill.staticLevel).thenReturn(99)
            `when`(bot.skill(id)).thenReturn(skill)
            `when`(bot.skills.getSkill(id)).thenReturn(skill)
        }
        InventoryProductionFixtures.bank(bot, *stock)
    }

    @Test fun bowWithBoltsRequestsArrowsAndUsesBankedCompatibleStock() {
        val bot = bot(Item(841), Item(877, 100))
        assertNull(CombatLoadout.find(bot, BotGearPurpose.RANGED))
        val arrows = CombatLoadout.missingAmmunition(bot, Skill.RANGED)!!
        assertNotEquals(877, arrows)

        InventoryProductionFixtures.bank(bot, Item(arrows, 100))
        val supplied = CombatLoadout.find(bot, BotGearPurpose.RANGED)!!
        assertEquals(841, supplied.gear[Equipment.WEAPON])
        assertEquals(arrows, supplied.rangedAmmunition)
        assertNull(CombatLoadout.find(bot, BotGearPurpose.RANGED, carriedOnly = true))
    }

    @Test fun crossbowWithArrowsRequestsBolts() {
        val bot = bot(Item(837), Item(882, 100))
        assertNull(CombatLoadout.find(bot, BotGearPurpose.RANGED))
        val bolts = CombatLoadout.missingAmmunition(bot, Skill.RANGED)!!
        InventoryProductionFixtures.bank(bot, Item(bolts, 100))
        assertEquals(bolts, CombatLoadout.find(bot, BotGearPurpose.RANGED)!!.rangedAmmunition)
    }

    @Test fun thrownStackAndCrystalBowNeedNoSeparateAmmunition() {
        val thrown = CombatLoadout.find(bot(Item(864, 100)), BotGearPurpose.RANGED)!!
        assertEquals(864, thrown.rangedAmmunition)
        val owner = bot(Item(4214))
        val crystal = CombatLoadout.find(owner, BotGearPurpose.RANGED)!!
        assertEquals(4214, crystal.gear[Equipment.WEAPON])
        assertNull(crystal.rangedAmmunition)
        `when`(owner.skill(Skill.AGILITY).level).thenReturn(49)
        `when`(owner.skill(Skill.AGILITY).staticLevel).thenReturn(49)
        assertNull(CombatLoadout.find(owner, BotGearPurpose.RANGED))
    }
}
