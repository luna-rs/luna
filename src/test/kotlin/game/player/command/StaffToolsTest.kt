package game.player.command

import api.bot.script.InventoryProductionFixtures
import io.luna.LunaContext
import io.luna.game.model.def.VarpDefinition
import io.luna.game.model.mob.combat.state.PlayerWeaponSpecialBar
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.PlayerRights.ADMINISTRATOR
import io.luna.game.model.mob.PlayerRights.DEVELOPER
import io.luna.game.model.mob.PlayerRights.MODERATOR
import io.luna.game.model.mob.PlayerRights.PLAYER
import io.luna.game.model.mob.Skill
import io.luna.net.client.GameClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Checks the rank rules and healing behind the staff commands.
 *
 * @author cbartram
 */
class StaffToolsTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initializeCombat()
            if (VarpDefinition.ALL.get(PlayerWeaponSpecialBar.SPECIAL_ENERGY_VARP).isEmpty) {
                VarpDefinition.ALL.storeDefinition(VarpDefinition(PlayerWeaponSpecialBar.SPECIAL_ENERGY_VARP, 0))
            }
        }
    }

    private fun player(): Player {
        val context = mock(LunaContext::class.java, RETURNS_DEEP_STUBS)
        `when`(context.game.thread).thenReturn(Thread.currentThread())
        return Player(context, PlayerCredentials("healer", "fixture")).also {
            it.setClient(mock(GameClient::class.java, RETURNS_DEEP_STUBS))
        }
    }

    @Test
    fun readsRankNames() {
        assertEquals(PLAYER, StaffTools.rank("player"))
        assertEquals(MODERATOR, StaffTools.rank("Mod"))
        assertEquals(ADMINISTRATOR, StaffTools.rank("administrator"))
        assertEquals(DEVELOPER, StaffTools.rank("dev"))
        assertNull(StaffTools.rank("owner"))
    }

    @Test
    fun onlyLowerRanksCanBePunished() {
        assertTrue(StaffTools.outranks(MODERATOR, PLAYER))
        assertTrue(StaffTools.outranks(ADMINISTRATOR, MODERATOR))
        assertFalse(StaffTools.outranks(MODERATOR, MODERATOR))
        assertFalse(StaffTools.outranks(MODERATOR, ADMINISTRATOR))
        assertFalse(StaffTools.outranks(DEVELOPER, DEVELOPER))
    }

    @Test
    fun administratorsChangeOnlyLowerRanksToLowerRanks() {
        assertTrue(StaffTools.canChangeRank(ADMINISTRATOR, PLAYER, MODERATOR))
        assertTrue(StaffTools.canChangeRank(ADMINISTRATOR, MODERATOR, PLAYER))
        assertFalse(StaffTools.canChangeRank(ADMINISTRATOR, PLAYER, ADMINISTRATOR))
        assertFalse(StaffTools.canChangeRank(ADMINISTRATOR, PLAYER, DEVELOPER))
        assertFalse(StaffTools.canChangeRank(ADMINISTRATOR, ADMINISTRATOR, PLAYER))
        assertFalse(StaffTools.canChangeRank(ADMINISTRATOR, DEVELOPER, PLAYER))
    }

    @Test
    fun developersMakeAnyChangeIncludingUndoingADeveloper() {
        assertTrue(StaffTools.canChangeRank(DEVELOPER, PLAYER, DEVELOPER))
        assertTrue(StaffTools.canChangeRank(DEVELOPER, ADMINISTRATOR, PLAYER))
        assertTrue(StaffTools.canChangeRank(DEVELOPER, DEVELOPER, MODERATOR))
    }

    @Test
    fun healRestoresDrainedSkillsAndEnergy() {
        val plr = player()
        SkillLevels.set(plr, Skill.PRAYER, 40)
        plr.skill(Skill.HITPOINTS).level = 3
        plr.skill(Skill.PRAYER).level = 0
        plr.skill(Skill.ATTACK).level = 0
        plr.runEnergy = 20.0
        plr.combat.specialBar.energy = 10

        StaffTools.heal(plr)

        assertEquals(10, plr.skill(Skill.HITPOINTS).level)
        assertEquals(40, plr.skill(Skill.PRAYER).level)
        assertEquals(1, plr.skill(Skill.ATTACK).level)
        assertEquals(100.0, plr.runEnergy)
        assertEquals(100, plr.combat.specialBar.energy)
    }

    @Test
    fun healKeepsBoosts() {
        val plr = player()
        SkillLevels.set(plr, Skill.STRENGTH, 50)
        plr.skill(Skill.STRENGTH).boost(5)

        StaffTools.heal(plr)

        assertEquals(55, plr.skill(Skill.STRENGTH).level)
    }
}
