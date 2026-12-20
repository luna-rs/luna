package io.luna.game.model.mob

import api.bot.script.InventoryProductionFixtures
import io.luna.Luna
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPkPreference
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Tests how much experience bots and players get for the same work.
 *
 * @author cbartram
 */
class BotExperienceTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    private val bots = Luna.settings().bots().experienceMultiplier()

    private fun skill(mob: Mob, id: Int) = SkillSet(mob).also { it.isFiringEvents = false }.getSkill(id)

    private fun bot(serverBot: Boolean = true): Bot = InventoryProductionFixtures.bot().also {
        `when`(it.isBot).thenReturn(serverBot)
        `when`(it.preferences.isSkiller).thenReturn(false)
    }

    @Test fun botGetsTheRateOfBots() {
        val mining = skill(bot(), Skill.MINING)
        mining.addExperience(17.5)
        assertEquals(17.5 * bots, mining.experience)
    }

    @Test fun playersAndDeveloperAccountsGetTheRateOfPlayers() {
        val players = Luna.settings().game().experienceMultiplier()
        assertNotEquals(players, bots, "The settings have to tell the two rates apart.")
        for (mob in listOf(mock(Player::class.java), bot(serverBot = false))) {
            val mining = skill(mob, Skill.MINING)
            mining.addExperience(17.5)
            assertEquals(17.5 * players, mining.experience)
        }
    }

    @Test fun skillerStillGetsNoCombatExperience() {
        val skiller = bot()
        `when`(skiller.preferences.isSkiller).thenReturn(true)
        val attack = skill(skiller, Skill.ATTACK)
        attack.addExperience(400.0)
        assertEquals(0.0, attack.experience)
    }

    /**
     * The multiplier must not carry an account past the level its build stops at.
     */
    @Test fun buildStillStopsAtItsLevel() {
        val pure = bot()
        val pk = mock(BotPkPreference::class.java, RETURNS_DEEP_STUBS)
        `when`(pk.build().targetLevel(Skill.ATTACK)).thenReturn(40)
        `when`(pure.preferences.pk).thenReturn(pk)
        val attack = skill(pure, Skill.ATTACK)
        attack.experience = SkillSet.experienceForLevel(40) - 10.0
        attack.addExperience(400.0)
        assertEquals(SkillSet.experienceForLevel(40).toDouble(), attack.experience)
        assertEquals(40, attack.staticLevel)
    }
}
