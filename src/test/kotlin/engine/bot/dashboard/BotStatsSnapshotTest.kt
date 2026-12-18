package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Tests the snapshot of a bot's skills and condition.
 *
 * @author cbartram
 */
class BotStatsSnapshotTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    private lateinit var bot: Bot

    @BeforeEach fun setup() {
        bot = InventoryProductionFixtures.bot()
        val skills = SkillSet(bot).also { it.isFiringEvents = false }
        `when`(bot.skills).thenReturn(skills)
        `when`(bot.combatLevel).thenReturn(3)
    }

    private fun skill(id: Int) = bot.skills.getSkill(id)

    private fun snapshot() = BotStatsSnapshot.of(bot)

    @Test fun newBotHasEverySkillAtItsFirstLevel() {
        val skills = snapshot().skills

        assertEquals(Skill.NAMES, skills.map { it.name })
        assertEquals(SkillSnapshot("Hitpoints", 10, 10, 1_300), skills[Skill.HITPOINTS])
        assertEquals(setOf(SkillSnapshot("Attack", 1, 1, 0)),
            skills.filter { it.name != "Hitpoints" }.map { it.copy(name = "Attack") }.toSet())
    }

    @Test fun boostsAndDrainsOnlyMoveTheCurrentLevel() {
        for (id in listOf(Skill.ATTACK, Skill.STRENGTH)) skill(id).experience = SkillSet.experienceForLevel(60).toDouble()
        skill(Skill.ATTACK).level = 65
        skill(Skill.STRENGTH).level = 52

        val skills = snapshot().skills

        assertEquals(SkillSnapshot("Attack", 60, 65, 273_742), skills[Skill.ATTACK])
        assertEquals(SkillSnapshot("Strength", 60, 52, 273_742), skills[Skill.STRENGTH])
    }

    @Test fun conditionIsWhatTheBotHasLeft() {
        skill(Skill.HITPOINTS).experience = SkillSet.experienceForLevel(50).toDouble()
        skill(Skill.HITPOINTS).level = 31
        skill(Skill.PRAYER).experience = SkillSet.experienceForLevel(43).toDouble()
        skill(Skill.PRAYER).level = 12
        `when`(bot.combatLevel).thenReturn(58)
        `when`(bot.runEnergy).thenReturn(76.9)
        `when`(bot.combat.specialBar.energy).thenReturn(40)
        `when`(bot.status.isPoisoned()).thenReturn(true)
        `when`(bot.status.poisonDamageLeft()).thenReturn(9)

        assertEquals(BotStatsSnapshot(58, 31, 50, 12, 43, 76, 40, true, 9, emptyList()),
            snapshot().copy(skills = emptyList()))
    }

    @Test fun healthyBotIsNotPoisoned() {
        assertFalse(snapshot().poisoned)
        assertEquals(0, snapshot().poisonDamage)
    }

    @Test fun snapshotDoesNotFollowTheBot() {
        val before = snapshot()

        skill(Skill.ATTACK).experience = SkillSet.experienceForLevel(60).toDouble()

        assertEquals(SkillSnapshot("Attack", 1, 1, 0), before.skills[Skill.ATTACK])
        assertThrows(UnsupportedOperationException::class.java) { (before.skills as MutableList).clear() }
    }
}
