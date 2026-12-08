package game.bot.scripts.food

import api.bot.action.FoodSupplyAcquisition
import api.bot.action.food.BotFood
import api.bot.script.DynamicBotScript
import api.predef.fishing
import engine.bot.coordinator.skill.FishingScriptFactory
import game.bot.scripts.skills.FishBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * The [BotFood.Way.FOOD_CATCH] session: fishes for up to [needed] fish whose meal counts, then cooks what it owns.
 *
 * It fishes with the best tool it owns, bait and all, for up to 20 minutes, and stops once the catch is in. Then it
 * cooks the best raw food it owns, for up to 20 minutes more.
 *
 * @author TheLining
 */
class MakeFoodScript(bot: Bot, private val needed: Int) : DynamicBotScript(bot) {

    companion object {

        /**
         * @return The fishing for [needed] fish, or `null` if the bot owns no tool and bait for a fish it can cook
         * into a meal that counts.
         */
        fun fishing(bot: Bot, needed: Int): FishBotScript? {
            val script = FishingScriptFactory.forFoodReserve(bot, needed) ?: return null
            val fishing = minOf(bot.fishing.level, bot.fishing.staticLevel)
            val ids = BotFood.countedIds(bot)
            val catches = script.selectedTool.fish.filter { it.level <= fishing }.mapTo(HashSet()) { it.id }
            return script.takeIf { FoodSupplyAcquisition.recipes(bot).any { it.raw in catches && it.cooked in ids } }
        }

        /**
         * @return Whether the bot can fish and cook food that counts.
         */
        fun mayTry(bot: Bot): Boolean = fishing(bot, BotFood.MONSTER_TRIP) != null
    }

    /**
     * How far the session has got: fishing, then cooking, then done.
     */
    private var stage = 0

    override suspend fun run(): Boolean {
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        val next = when (stage++) {
            0 -> fishing(bot, needed)?.also { bot.log("Food: fishing for $needed with ${it.selectedTool.name}.") }
            1 -> {
                val ids = BotFood.countedIds(bot)
                FoodSupplyAcquisition(bot, handler).cookOwned(needed, ::allowed) { it.cooked in ids }
            }
            else -> null
        } ?: return true
        if (!allowed()) return true
        bot.scriptStack.pushHead(next)
        return false
    }
}
