package game.bot.scripts.food

import api.bot.action.FoodSupplyAcquisition
import api.bot.action.food.BotFood
import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import engine.bot.coordinator.skill.FishingScriptFactory
import game.bot.scripts.skills.FishBotScript
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotFood.Way.FOOD_CATCH] session: fishes for up to [needed] fish whose meal counts, then cooks what it owns.
 *
 * It fishes for up to 20 minutes, then gives the cookable catches one shared 20-minute budget.
 *
 * @author TheLining
 */
class MakeFoodScript(bot: Bot, private val needed: Int) : BotScript(bot) {

    companion object {
        private val cookingBudget = 20.minutes
        private const val MAX_FOOD_TARGET = 3 * BotFood.PK_TRIP

        /**
         * @return The fishing for [needed] fish, or `null` if the bot owns no tool and bait for a fish it can cook
         * into a meal that counts.
         */
        fun fishing(bot: Bot, needed: Int, duration: Duration = 20.minutes): FishBotScript? =
            FishingScriptFactory.forFoodReserve(bot, needed, duration)

        /**
         * @return Whether the bot can fish and cook food that counts.
         */
        fun mayTry(bot: Bot): Boolean = fishing(bot, BotFood.MONSTER_TRIP) != null
    }

    /** The fish and cooking children use their own snapshots. This saves the remaining errand between children. */
    class FoodReserveData : BotScriptData() {
        var needed = 0
        var target = 0
        var cookUntil = 0L
        var tried = emptySet<Int>()
        var toppedUp = false

        override fun save(data: JsonObject) {
            data.addProperty("needed", needed)
            data.addProperty("target", target)
            data.addProperty("cook_until", cookUntil)
            data.addProperty("topped_up", toppedUp)
            data.add("tried_raw", JsonArray().also { array -> tried.sorted().forEach { array.add(it) } })
        }

        override fun load(data: JsonObject) {
            needed = data.get("needed").asInt
            target = data.get("target").asInt
            cookUntil = data.get("cook_until").asLong
            toppedUp = data.get("topped_up").asBoolean
            tried = data.getAsJsonArray("tried_raw").map { it.asInt }.toSet()
            require(needed in 1..MAX_FOOD_TARGET && (target == 0 || target in needed..MAX_FOOD_TARGET) &&
                cookUntil >= 0L && tried.size <= MAX_FOOD_TARGET && tried.all { it in 0..0xffff })
        }
    }

    private var target = 0
    private var cookUntil = 0L
    private val tried = hashSetOf<Int>()
    private var toppedUp = false

    constructor(bot: Bot, data: FoodReserveData) : this(bot, data.needed) {
        target = data.target
        cookUntil = data.cookUntil.coerceAtMost(System.currentTimeMillis() + cookingBudget.inWholeMilliseconds)
        tried += data.tried
        toppedUp = data.toppedUp
    }

    override fun snapshot(): FoodReserveData = FoodReserveData().also {
        it.needed = needed
        it.target = target
        it.cookUntil = cookUntil
        it.tried = tried.toSet()
        it.toppedUp = toppedUp
    }

    override suspend fun run(): Boolean {
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        if (target == 0) {
            target = (BotFood.count(bot).toLong() + needed).coerceAtMost(MAX_FOOD_TARGET.toLong()).toInt()
            val fishing = fishing(bot, target - BotFood.count(bot))
            if (fishing != null && allowed()) {
                bot.log("Food: fishing for $needed with ${fishing.selectedTool.name}.")
                bot.scriptStack.pushHead(fishing)
                return false
            }
        }
        val now = System.currentTimeMillis()
        if (cookUntil == 0L) cookUntil = now + cookingBudget.inWholeMilliseconds
        val time = (cookUntil - now).milliseconds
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
        if (!toppedUp && tried.isNotEmpty() && deficit > 0 && allowed()) {
            toppedUp = true
            val timeLeft = (cookUntil - System.currentTimeMillis()).milliseconds
            val extra = fishing(bot, deficit, minOf(5.minutes, timeLeft))
            if (extra != null) {
                tried.clear()
                bot.scriptStack.pushHead(extra)
                return false
            }
        }
        if (allowed() && bot.inventory.any { it?.id in ids }) {
            withTimeoutOrNull(2.minutes) { BankFetch.depositAll(bot) }
        }
        return true
    }
}
