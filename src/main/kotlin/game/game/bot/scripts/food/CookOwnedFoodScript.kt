package game.bot.scripts.food

import engine.bot.coordinator.skill.OwnedRestock
import api.bot.action.food.BotFood
import api.bot.script.DynamicBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * The [BotFood.Way.FOOD_COOK] session: compares the cost of cooking owned supplies with buying meals
 * and revisits the remaining bites after each batch.
 *
 * @author TheLining
 */
class CookOwnedFoodScript(bot: Bot, private val needed: Int) : DynamicBotScript(bot) {

    private val target = BotFood.count(bot) + needed

    override suspend fun run(): Boolean {
        val remaining = target - BotFood.count(bot)
        return remaining <= 0 || !OwnedRestock.food(bot, remaining)
    }
}
