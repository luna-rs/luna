package game.player.command

import api.bot.script.InventoryProductionFixtures
import io.luna.LunaContext
import io.luna.game.event.impl.SkillChangeEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.net.client.GameClient
import io.luna.net.msg.GameMessageWriter
import io.luna.net.msg.out.SkillUpdateMessageWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * Checks the skill lookup and level setting behind `::setlevel` and `::set_skill`.
 *
 * @author cbartram
 */
class SkillLevelsTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun initialize() {
            InventoryProductionFixtures.initializeCombat()
        }
    }

    private val context: LunaContext = mock(LunaContext::class.java, RETURNS_DEEP_STUBS).also {
        `when`(it.game.thread).thenReturn(Thread.currentThread())
    }

    private val client: GameClient = mock(GameClient::class.java, RETURNS_DEEP_STUBS)

    private val player = Player(context, PlayerCredentials("leveller", "fixture")).also { it.setClient(client) }

    @Test
    fun findsEverySkillByNameInAnyCase() {
        for ((id, name) in Skill.NAMES.withIndex()) {
            assertEquals(id, SkillLevels.find(name))
            assertEquals(id, SkillLevels.find(name.lowercase()))
            assertEquals(id, SkillLevels.find(name.uppercase()))
        }
    }

    @Test
    fun findsShortNamesAndIds() {
        assertEquals(Skill.WOODCUTTING, SkillLevels.find("wc"))
        assertEquals(Skill.HITPOINTS, SkillLevels.find("HP"))
        assertEquals(Skill.RUNECRAFTING, SkillLevels.find("rc"))
        assertEquals(Skill.DEFENCE, SkillLevels.find("defense"))
        assertEquals(Skill.WOODCUTTING, SkillLevels.find(" 8 "))
        assertEquals(Skill.ATTACK, SkillLevels.find("0"))
        assertEquals(Skill.RUNECRAFTING, SkillLevels.find("20"))
    }

    @Test
    fun findsNothingForUnknownInput() {
        for (input in listOf("", " ", "wood", "woodcutting34", "21", "-1", "hunter", "construction")) {
            assertNull(SkillLevels.find(input), "input [$input]")
        }
    }

    @Test
    fun setsTheStaticAndCurrentLevelWithoutLevelUpEvents() {
        SkillLevels.set(player, Skill.WOODCUTTING, 34)

        val woodcutting = player.skill(Skill.WOODCUTTING)
        assertEquals(34, woodcutting.staticLevel)
        assertEquals(34, woodcutting.level)
        assertEquals(SkillSet.experienceForLevel(34).toDouble(), woodcutting.experience)
        assertTrue(player.skills.isFiringEvents)
        verify(player.plugins, never()).post(any(SkillChangeEvent::class.java))

        val sent = ArgumentCaptor.forClass(GameMessageWriter::class.java)
        verify(client, atLeastOnce()).queue(sent.capture())
        assertEquals(1, sent.allValues.count { it is SkillUpdateMessageWriter })
    }

    @Test
    fun lowersALevelAndItsExperience() {
        SkillLevels.set(player, Skill.HITPOINTS, 99)
        SkillLevels.set(player, Skill.HITPOINTS, 10)

        val hitpoints = player.skill(Skill.HITPOINTS)
        assertEquals(10, hitpoints.staticLevel)
        assertEquals(10, hitpoints.level)
        assertEquals(SkillSet.experienceForLevel(10).toDouble(), hitpoints.experience)
    }

    @Test
    fun updatesTheCombatLevel() {
        assertEquals(3, player.combatLevel)
        SkillLevels.set(player, Skill.ATTACK, 99)
        assertEquals(35, player.combatLevel)
    }

    @Test
    fun rejectsLevelsOutsideOneToNinetyNine() {
        assertThrows(IllegalArgumentException::class.java) { SkillLevels.set(player, Skill.MINING, 0) }
        assertThrows(IllegalArgumentException::class.java) { SkillLevels.set(player, Skill.MINING, 100) }
        assertEquals(1, player.skill(Skill.MINING).staticLevel)
    }
}
