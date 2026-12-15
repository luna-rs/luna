package game.bot.scripts.food

import api.bot.action.FoodSupplyAcquisition
import api.bot.action.food.BotFood
import api.bot.action.trading.BotFoodDemand
import api.bot.action.trading.BotMarketCooldown
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePrice
import api.bot.action.trading.BotTradePurpose
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.predef.ext.totalItemAmount
import api.predef.itemName
import game.bot.scripts.trading.TradeBotScript
import game.skill.cooking.cookFood.CookingSuccess
import game.skill.cooking.cookFood.Food as RawFood
import game.skill.fishing.catchFish.Fish
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot

/**
 * A fish seller's after-fishing session, or a sale of what is left over after fishing for food: sells the catch the
 * bot holds beyond its keep at the nearest market with a free trading spot, raw or cooked, whichever pays.
 *
 * A kind of fish is sold raw when a raw one fetches more than a cooked one, counting the share the bot would burn on
 * a range ([sellsRaw]); otherwise the bot cooks it first, at most [COOKED_KINDS] kinds, the best first. Then it cooks
 * what its own keep still lacks from the fish it sells raw. Last, it offers the kind of fish worth most, raw or cooked,
 * in one marketplace sale. The sale holds back the food the bot keeps, as every sale does, so only the surplus goes.
 *
 * @author TheLining
 */
class SellCatchScript(bot: Bot) : DynamicBotScript(bot) {

    companion object {

        /**
         * The fewest fish worth a market trip.
         */
        const val LEAST_SALE = 10

        /**
         * How many kinds of raw fish one session cooks to sell.
         */
        private const val COOKED_KINDS = 2

        /**
         * The raw fish a bot can catch and someone can cook. Karambwanji is bait.
         */
        private val RAW: Set<Int> by lazy {
            val catches = Fish.entries.filter { it != Fish.KARAMBWANJI }.mapTo(HashSet()) { it.id }
            RawFood.entries.filter { it.raw in catches }.mapTo(HashSet()) { it.raw }
        }

        /**
         * The meals those raw fish cook into.
         */
        private val COOKED: Set<Int> by lazy { RawFood.entries.filter { it.raw in RAW }.mapTo(HashSet()) { it.cooked } }

        /**
         * @return Whether the bot may sell its catch now: it is ready to sell again, a market has a free spot, and
         * it would hold at least [LEAST_SALE] fish beyond its keep.
         */
        fun mayTry(bot: Bot): Boolean = BotMarketCooldown.ready(bot, BotTradePurpose.SELL) &&
            BotMarketplace.entries.any { it.hasAvailableTradingSpot(bot) } && spare(bot) >= LEAST_SALE

        /**
         * @return Whether the bot sells [recipe]'s fish raw: one raw fetches more at the guide price than one cooked
         * does, counting the share the bot would burn on a range.
         */
        fun sellsRaw(bot: Bot, recipe: RawFood): Boolean {
            val economy = bot.world.economy
            val cooking = bot.skill(Skill.COOKING)
            val unburnt = CookingSuccess.successRate(recipe, minOf(cooking.staticLevel, cooking.level), false)
            return economy.getPrice(recipe.raw) > economy.getPrice(recipe.cooked) * unburnt
        }

        /**
         * @return The fish the bot would hold beyond its keep once it has cooked what it sells cooked and what its
         * keep lacks. As in a trade, the keep holds the best-healing food that counts first. Burnt fish is not
         * foreseen.
         */
        fun spare(bot: Bot): Long {
            val recipes = FoodSupplyAcquisition.recipes(bot).filter { it.raw in RAW }.associateBy { it.raw }
            val fish = HashMap<Int, Long>()
            val soldRaw = ArrayList<RawFood>()
            for (raw in RAW) {
                val amount = bot.totalItemAmount(raw).toLong()
                if (amount < 1) continue
                val recipe = recipes[raw]
                if (recipe != null && !sellsRaw(bot, recipe)) {
                    fish.merge(recipe.cooked, amount, Long::plus)
                } else {
                    fish.merge(raw, amount, Long::plus)
                    recipe?.let(soldRaw::add)
                }
            }
            for (cooked in COOKED) {
                val amount = bot.totalItemAmount(cooked).toLong()
                if (amount > 0) fish.merge(cooked, amount, Long::plus)
            }
            if (fish.isEmpty()) return 0L
            val counted = BotFood.countedIds(bot)
            val food = HashMap(fish)
            for (id in counted) {
                val amount = bot.totalItemAmount(id).toLong()
                if (amount > 0) food.putIfAbsent(id, amount)
            }
            var keep = BotFood.retainedFood(bot).toLong()
            var spare = 0L
            for ((id, amount) in food.entries.sortedByDescending { BotFoodDemand.remainingHealing(it.key) }) {
                val bites = BotFood.bites(id)
                val held = if (id in counted) minOf(amount, (keep.coerceAtLeast(0L) + bites - 1) / bites) else 0L
                keep -= held * bites
                if (id in fish) spare += amount - held
            }
            for (recipe in soldRaw.filter { it.cooked in counted }
                .sortedByDescending { BotFoodDemand.remainingHealing(it.cooked) }) {
                if (keep <= 0L) break
                val bites = BotFood.bites(recipe.cooked)
                val cooked = minOf(fish.getValue(recipe.raw), (keep + bites - 1) / bites)
                keep -= cooked * bites
                spare -= cooked
            }
            return spare
        }
    }

    /**
     * How far the cooking has got: kinds cooked to sell, then the keep, then the sale.
     */
    private var stage = 0

    /**
     * Whether the sale has been handed to its own script.
     */
    private var selling = false

    override suspend fun run(): Boolean {
        if (selling) return true
        fun allowed() = !isPaused() && !isTerminated() && bot.scriptStack.current() === this
        val acquisition = FoodSupplyAcquisition(bot, handler)
        if (stage < COOKED_KINDS) {
            val cook = acquisition.cookOwned(Int.MAX_VALUE, ::allowed) { it.raw in RAW && !sellsRaw(bot, it) }
            stage = if (cook == null) COOKED_KINDS else stage + 1
            if (cook != null) return child(cook, ::allowed)
        }
        if (stage == COOKED_KINDS) {
            stage++
            val lacking = BotFood.retainedFood(bot) - BotFood.count(bot)
            val ids = BotFood.countedIds(bot)
            val cook = if (lacking <= 0) null
                else acquisition.cookOwned(lacking, ::allowed) { it.raw in RAW && it.cooked in ids }
            if (cook != null) return child(cook, ::allowed)
        }
        if (!allowed()) return true
        val strategy = BotTradePrice.computePriceStrategy(bot)
        val sale = (RAW + COOKED).filter { bot.totalItemAmount(it) > 0 }
            .mapNotNull { BotTradeManager.computeTargetedSaleItem(bot, strategy, it) }
            .filter { it.item.amount >= LEAST_SALE }.maxByOrNull { it.totalPrice() }
        val market = BotMarketplace.entries.filter { it.hasAvailableTradingSpot(bot) }
            .minByOrNull { it.arrival.computeLongestDistance(bot.position) }
        if (sale == null || market == null) {
            bot.log("Food: no catch to sell.")
            return true
        }
        bot.log("Food: selling ${sale.item.amount} ${itemName(sale.item.id)} at ${market.name.lowercase()}.")
        selling = true
        return child(TradeBotScript(bot, BotTradePurpose.SELL, market, saleTarget = sale.item.id), ::allowed)
    }

    /**
     * Runs [script] before this one resumes, unless this one may no longer act.
     *
     * @return Whether this script is done.
     */
    private fun child(script: BotScript, allowed: () -> Boolean): Boolean {
        if (!allowed()) return true
        bot.scriptStack.pushHead(script)
        return false
    }
}
