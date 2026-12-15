package game.bot.scripts.food

import api.bot.action.FoodSupplyAcquisition
import api.bot.action.food.BotFood
import api.bot.script.DynamicBotScript
import engine.bot.coordinator.skill.FishingScriptFactory
import game.bot.scripts.skills.FishBotScript
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The [BotFood.Way.FOOD_CATCH] session: fishes for up to [needed] fish whose meal counts, then cooks what it owns.
 *
 * It fishes for up to 20 minutes, then gives the cookable catches one shared 20-minute budget.
 *
 * @author TheLining
 */
class MakeFoodScript(bot: Bot, private val needed: Int) : DynamicBotScript(bot) {

    companion object {

        /**
         * @return The fishing for [needed] fish, or `null` if the bot owns no tool and bait for a fish it can cook
         * into a meal that counts.
         */
        fun fishing(bot: Bot, needed: Int): FishBotScript? = FishingScriptFactory.forFoodReserve(bot, needed)

        /**
         * @return Whether the bot can fish and cook food that counts.
         */
        fun mayTry(bot: Bot): Boolean = fishing(bot, BotFood.MONSTER_TRIP) != null
    }

    private var target = 0
    private var cookingStarted: TimeMark? = null
    private val tried = hashSetOf<Int>()

    override suspend fun run(): Boolean {
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        if (target == 0) {
            target = BotFood.count(bot) + needed
            val fishing = fishing(bot, needed)
            if (fishing != null && allowed()) {
                bot.log("Food: fishing for $needed with ${fishing.selectedTool.name}.")
                bot.scriptStack.pushHead(fishing)
                return false
            }
        }
        val start = cookingStarted ?: TimeSource.Monotonic.markNow().also { cookingStarted = it }
        val time = 20.minutes - start.elapsedNow()
        val ids = BotFood.countedIds(bot)
        val deficit = target - BotFood.count(bot)
        val cook = withTimeoutOrNull(time) {
            FoodSupplyAcquisition(bot, handler).cookOwned(deficit, ::allowed, time) {
                it.cooked in ids && it.raw !in tried
            }
        }
        val raw = cook?.selectedFood?.raw
        if (cook != null && raw != null && allowed()) {
            tried += raw
            bot.scriptStack.pushHead(cook)
            return false
        }
        if (allowed() && bot.inventory.any { it?.id in ids }) {
            withTimeoutOrNull(2.minutes) { handler.banking.travelToBankDepositAll() }
        }
        return true
    }
}
