package game.bot.scripts.food

import api.bot.action.FoodSupplyAcquisition
import api.bot.action.food.BotFood
import api.bot.script.DynamicBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * The [BotFood.Way.FOOD_COOK] session: banks, then cooks up to [needed] of the best raw food the bot owns whose meal
 * counts for it, and ends when the cooking does.
 *
 * @author TheLining
 */
class CookOwnedFoodScript(bot: Bot, private val needed: Int) : DynamicBotScript(bot) {

    /**
     * Whether the cooking has been handed to its own script.
     */
    private var cooking = false

    override suspend fun run(): Boolean {
        if (cooking) return true
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        val ids = BotFood.countedIds(bot)
        val cook = FoodSupplyAcquisition(bot, handler).cookOwned(needed, ::allowed) { it.cooked in ids } ?: return true
        if (!allowed()) return true
        cooking = true
        bot.scriptStack.pushHead(cook)
        return false
    }
}
