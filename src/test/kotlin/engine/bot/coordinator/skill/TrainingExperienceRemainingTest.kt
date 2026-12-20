package engine.bot.coordinator.skill

import api.bot.script.InventoryProductionFixtures
import io.luna.Luna
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Tests that production is planned for the experience that bots really get from a recipe.
 *
 * @author cbartram
 */
class TrainingExperienceRemainingTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private val bot: Bot = InventoryProductionFixtures.bot().also { `when`(it.isBot).thenReturn(true) }

    private val firemaking = SkillSet(bot).also { it.isFiringEvents = false }.getSkill(Skill.FIREMAKING)
        .also { `when`(bot.skill(Skill.FIREMAKING)).thenReturn(it) }

    private fun remaining() = BotProductionPlanner.trainingExperienceRemaining(bot, Skill.FIREMAKING)

    @Test fun workForTheRemainingExperienceReachesTheGoal() {
        firemaking.experience = SkillSet.experienceForLevel(99) - 8_000.0
        assertEquals(8_000.0 / Luna.settings().bots().experienceMultiplier(), remaining())

        firemaking.addExperience(remaining())

        assertEquals(99, firemaking.staticLevel)
        assertEquals(0.0, remaining())
    }

    @Test fun nothingRemainsPastTheGoal() {
        firemaking.experience = SkillSet.experienceForLevel(99) + 500.0
        assertEquals(0.0, remaining())
    }
}
