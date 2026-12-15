package api.bot.action

import api.bot.action.food.BotFood
import api.bot.script.InventoryProductionFixtures
import game.skill.cooking.cookFood.Food
import io.luna.game.model.mob.Skill
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

class FishingFoodReserveTest {
    companion object {
        @JvmStatic @BeforeAll fun definitions() = InventoryProductionFixtures.initialize()
    }

    @Test fun catchStockSurvivesRelogAndKeepsTheSingleTripFallback() {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.personality.confidence).thenReturn(1.0)
        `when`(bot.personality.intelligence).thenReturn(0.0)
        assertEquals(BotFood.MONSTER_TRIP, BotFood.keep(bot))
        assertEquals(BotFood.MONSTER_TRIP, BotFood.retainedFood(bot))
        val target = BotFood.catchTarget(BotFood.MONSTER_TRIP)
        assertEquals(3 * BotFood.MONSTER_TRIP, target)

        bot.attributes().load(mapOf("bot_caught_food_target@java.lang.Integer" to target))
        assertEquals(target, BotFood.retainedFood(bot))
        assertEquals(BotFood.MONSTER_TRIP, BotFood.keep(bot))
        assertEquals(target, bot.attributes().save().getValue("bot_caught_food_target@java.lang.Integer"))
    }

    @Test fun theReserveCountsOnlyCatchTheBotCanCookAndUse() {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.username).thenReturn("fishing reserve fixture")
        `when`(bot.skill(Skill.HITPOINTS).staticLevel).thenReturn(90)
        `when`(bot.skill(Skill.COOKING).staticLevel).thenReturn(Food.LOBSTER.lvl)
        `when`(bot.skill(Skill.COOKING).level).thenReturn(Food.LOBSTER.lvl)
        val recipes = FoodSupplyAcquisition.reserveRecipes(bot)
        assertTrue(Food.LOBSTER in recipes)
        assertFalse(Food.SHRIMP in recipes)
        `when`(bot.skill(Skill.COOKING).level).thenReturn(Food.LOBSTER.lvl - 1)
        assertFalse(Food.LOBSTER in FoodSupplyAcquisition.reserveRecipes(bot))
    }
}
