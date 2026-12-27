package engine.bot.coordinator.skill

import api.attr.Attr
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplySources
import api.bot.action.food.BotFood
import api.bot.action.trading.BotFoodDemand
import game.bot.scripts.trading.TradeBotScript
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.BotScript
import api.bot.script.InventoryBotScript
import api.bot.script.ProductionChainEconomics
import api.bot.script.ProductionEconomics
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.ProductionRecipe
import api.bot.script.ProductionStage
import api.bot.script.ProductionStockGoal
import api.predef.ext.totalItemAmount
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import kotlin.math.ceil
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Quotes personal supplies at the point of purchase. The paused buyer recalculates its shortfall
 * after the normal production scripts bank their results, including partial and failed batches.
 *
 * @author lare96
 */
internal object OwnedRestock {
    private val attempts = Attr.map<Int, Attempt>()
    private val session = 2.hours

    /**
     * An unchanged shortfall after a failed handoff must be allowed to reach the buyer.
     *
     * @author lare96
     */
    private data class Attempt(val owned: Int, val retryAfter: Long)

    /**
     * Compares paths by cost per usable output, with processing time breaking ties.
     *
     * @author lare96
     */
    private data class Choice(val output: Int, val path: List<ProductionStage>, val operations: Int,
                              val cost: Double, val ticks: Double, val fees: Long, val goal: Int)

    /**
     * Calculates the economic cost of one expected usable piece, including native fees and failures.
     */
    internal fun unitCost(recipe: ProductionRecipe, output: Int, value: (Int) -> Long): Double {
        val perAction = recipe.valuedProducts[output] ?: return Double.POSITIVE_INFINITY
        val expected = perAction * recipe.productProbability
        if (expected <= 0) return Double.POSITIVE_INFINITY
        val total = recipe.coinCost + recipe.materials.entries.sumOf { (id, amount) ->
            value(id).toDouble() * amount
        }
        return total / expected
    }

    /**
     * Runs only whole sets of the external supplies needed by every stage of a path.
     */
    internal fun capacity(recipe: ProductionRecipe, limit: Int, stock: (Int) -> Long,
                          reserved: () -> Map<Int, Int>): Int {
        if (recipe.tools.any { stock(it) < 1 }) return 0
        var possible = limit
        for ((id, amount) in recipe.materials) {
            if (stock(id) < amount) return 0
            val free = (stock(id) - (reserved()[id] ?: 0)).coerceAtLeast(0L)
            possible = minOf(possible.toLong(), free / amount).toInt()
            if (possible < 1) return 0
        }
        if (recipe.coinCost > 0L) possible = minOf(possible.toLong(), stock(995) / recipe.coinCost).toInt()
        return possible
    }

    /**
     * Uses the same limit for direct and multi-stage batches. Only firm profitable orders qualify for surplus.
     */
    internal fun operations(needed: Int, outputPerAction: Int, chance: Double, capacity: Int,
                            affinity: Double, buyers: Int): Int {
        if (needed <= 0 || outputPerAction <= 0 || chance !in 0.0..1.0 || chance == 0.0 || capacity <= 0) return 0
        val personal = ceil(needed / (outputPerAction * chance)).toInt()
        if (personal >= capacity || buyers <= 0 || !affinity.isFinite()) return minOf(personal, capacity)
        val extra = (needed * 0.25 * affinity.coerceIn(0.0, 1.0)).toInt()
        return personal + minOf(extra / outputPerAction, buyers / outputPerAction, capacity - personal)
    }

    /**
     * Anonymous buying visits have no specific quote yet. Check concrete personal demand only.
     */
    fun personalNeeds(bot: Bot): Boolean {
        if (BotTradeIntentions.hasProductionPlan(bot)) return false
        return BotTradeIntentions.purchases(bot, System.currentTimeMillis()).any { wanted ->
            beforeBuy(bot, wanted.id, wanted.target - bot.totalItemAmount(wanted.id))
        }
    }

    /**
     * Food errands count bites. Generated market reserves count physical pieces across substitute foods.
     */
    fun food(bot: Bot, bites: Int): Boolean =
        start(bot, BotFood.countedIds(bot), bites, meals = true)

    /**
     * [missing] excludes delivered stock. Purchase targets are checked against the latest owned quantity.
     */
    fun beforeBuy(bot: Bot, id: Int, missing: Int, price: Long = Long.MAX_VALUE): Boolean {
        if (missing <= 0 || BotTradeIntentions.hasProductionPlan(bot)) return false
        if (BotFoodDemand.handles(bot, id)) {
            val need = BotFoodDemand.deficit(bot)
            return start(bot, BotFoodDemand.alternatives(bot), need,
                ceiling = price.toDouble())
        }
        return start(bot, setOf(id), missing, ceiling = price.toDouble())
    }

    /**
     * Search only products under consideration and reuse the catalogue's bounded path traversal.
     * No shopping decision, clock or action is inherited from the interrupted errand.
     */
    private fun start(bot: Bot, outputs: Set<Int>, missing: Int, meals: Boolean = false,
                      ceiling: Double = Double.POSITIVE_INFINITY): Boolean {
        if (missing <= 0 || !BotScript.ActionSafety.NON_COMBAT.allows(bot) ||
            bot.scriptStack.current() == null || BotTradeIntentions.hasProductionPlan(bot) ||
            (bot.scriptStack.current() as? InventoryBotScript)?.productionPlan != null) return false
        val now = System.currentTimeMillis()
        val recent = bot.attributes()[attempts.attr]
        recent.entries.removeIf { it.value.retryAfter <= now }
        val eligible = outputs.filter { id ->
            id in ProductionCatalogue.byOutput && recent[id]?.let {
                it.retryAfter > now && bot.totalItemAmount(id) <= it.owned
            } != true
        }
        if (eligible.isEmpty()) return false
        val reserves by lazy { BotTradeIntentions.retainedStock(bot) }
        val inventory = hashMapOf<Int, Long>()
        fun stock(id: Int): Long = inventory.getOrPut(id) {
            bot.inventory.computeAmountForId(id).toLong() + bot.bank.computeAmountForId(id)
        }
        val prices = hashMapOf<Int, Long>()
        fun value(id: Int): Long = prices.getOrPut(id) {
            bot.world.economy.getPrice(id).coerceAtLeast(1L)
        }
        val described = HashMap<ProductionCatalogue.Entry, ProductionRecipe?>()
        fun describe(entry: ProductionCatalogue.Entry): ProductionRecipe? {
            if (entry.profitOnly) return null
            if (entry !in described) described[entry] = entry.describe(bot)?.takeIf { recipe ->
                bot.skill(recipe.skill).staticLevel >= recipe.level && bot.skill(recipe.skill).level >= recipe.level &&
                    BotCombatActionHandler.mayGainExperience(bot, recipe.skill)
            }
            return described[entry]
        }
        val affinity = bot.preferences.activities[BotActivity.MERCHANTING] ?: 0.5
        var best: Choice? = null
        for (id in eligible) {
            val needed = if (meals) (missing - 1) / BotFood.bites(id) + 1 else missing
            if (needed <= 0) continue
            val bites = if (meals) BotFood.bites(id) else 1
            val purchase by lazy { minOf(ceiling, purchasePrice(bot, id, needed) / bites) }
            val buyers by lazy { NativeOutputDemand.depth(bot, id) }
            for (entry in ProductionCatalogue.byOutput[id].orEmpty()) {
                val native = describe(entry) ?: continue
                val paths = ProductionRecipePaths.forRecipe(native, ::describe, true)
                for (path in paths) {
                    val recipe = ProductionChainEconomics.aggregate(path) ?: continue
                    val outputPerAction = recipe.valuedProducts[id] ?: continue
                    val limit = ProductionEconomics.MAX_PRODUCTION_OPERATIONS / path.maxOf { it.operations }
                    val capacity = capacity(recipe, limit, ::stock) { reserves }
                    if (capacity < 1) continue
                    val expected = outputPerAction * recipe.productProbability
                    val cost = unitCost(recipe, id, ::value)
                    if (!worthMaking(cost, bites, purchase)) continue
                    val ticks = path.sumOf { BotProductionPlanner.processingTicks(it.recipe) * it.operations } / expected
                    val previous = best
                    if (previous != null && (cost / bites > previous.cost ||
                            cost / bites == previous.cost && ticks / bites >= previous.ticks)) continue
                    val depth = if (capacity * expected > needed && affinity > 0.0)
                        buyers.filter { it.unitPrice.toDouble() > cost }
                            .sumOf { it.quantity.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
                    val count = operations(needed, outputPerAction, recipe.productProbability, capacity, affinity, depth)
                    val goal = (ProductionCoordinator.stockAmount(bot, id) + ceil(expected * count).toLong())
                        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (goal < 1) continue
                    best = Choice(id, path, count, cost / bites, ticks / bites, recipe.coinCost * count, goal)
                }
            }
        }
        val choice = best ?: return false
        val recipes = choice.path.map { it.recipe }
        val caps = recipes.flatMap { it.materials.keys + it.tools }.associateWith { value(it).coerceAtLeast(1L) }
        if (caps.size > 64) return false
        val plan = try {
            ProductionPlan(recipes.first(), false, choice.operations, choice.fees, caps,
                now + session.inWholeMilliseconds, continuationRecipes = recipes.drop(1),
                stageRatios = choice.path.map { it.operations }, allowAcquisition = false,
                mode = ProductionMode.PRODUCTION, stockGoal = ProductionStockGoal(choice.output, choice.goal))
        } catch (failure: IllegalArgumentException) {
            bot.log("Invalid personal restock for ${choice.output}: ${failure.message}")
            return false
        }
        val work = BotProductionPlanner.continuePlan(bot, plan, session) ?: return false
        recent[choice.output] = Attempt(bot.totalItemAmount(choice.output), now + 5.minutes.inWholeMilliseconds)
        bot.scriptStack.pushHead(work)
        return true
    }

    internal fun worthMaking(unitCost: Double, portions: Int, purchase: Double): Boolean =
        unitCost.isFinite() && unitCost >= 0.0 && portions > 0 && unitCost / portions < purchase

    /**
     * Price a complete purchase at live stock depth. Thin listings can cover part of a batch even when
     * neither a shop nor one tier could fill it on its own.
     */
    private fun purchasePrice(bot: Bot, id: Int, amount: Int): Double {
        val shop = BotSupplySources.reachableQuote(bot, id, amount)
        val offers = TradeBotScript.carriedSupply(bot, setOf(id)).map { it.unitPrice.toDouble() to it.quantity }
        val sources = if (shop == null || shop.quantity < 1) offers else
            offers + (shop.totalCoins.toDouble() / shop.quantity to shop.quantity)
        var left = amount
        var coins = 0.0
        for ((price, quantity) in sources.sortedBy { it.first }) {
            val take = minOf(left, quantity)
            coins += take.toDouble() * price
            left -= take
            if (left == 0) return coins / amount
        }
        return Double.POSITIVE_INFINITY
    }
}
