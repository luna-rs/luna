package api.bot.script

import api.predef.SKILL_MAGIC
import api.predef.SKILL_RUNECRAFTING
import api.predef.SKILL_SMITHING
import engine.bot.coordinator.skill.RunecraftingScriptFactory.BIND_TIARA_KEY
import engine.bot.economy.BotProductionMetrics.Reason
import game.skill.runecrafting.equipTiara.Tiara
import game.bot.scripts.MakeCrystalKeyBotScript
import kotlin.math.ceil

/**
 * Native quantities and experience for one production operation, independent of owned stock.
 * Tools are retained rather than counted as consumed materials. Catalogues derive these values from
 * player recipes and retain their own spellbook, route, quest and secondary-skill eligibility checks.
 *
 * @author lare96
 */
data class ProductionRecipe(
    val key: String,
    val skill: Int,
    val level: Int,
    val materials: Map<Int, Int>,
    val tools: Set<Int>,
    val products: Map<Int, Int>,
    val experience: Double,
    val productProbability: Double = 1.0,
    val coinCost: Long = 0L,
    val zeroValueByproducts: Set<Int> = emptySet()
) {
    /**
     * Keeps physical byproducts in the recipe without using them to justify a profitable conversion.
     */
    val valuedProducts: Map<Int, Int> get() = products.filterKeys { it !in zeroValueByproducts }

    /**
     * Runecrafting talismans provide reusable altar access and are paid from the purchase budget.
     */
    internal val chargesToolCostsToBatch: Boolean get() = skill != SKILL_RUNECRAFTING

    init {
        require(key.isNotBlank() && key.length <= 128)
        require(skill >= 0 && level in 1..99)
        require(materials.isNotEmpty() && materials.size <= 8 && products.size <= 8 && tools.size <= 8)
        require((materials.entries + products.entries).all { (id, amount) -> id >= 0 && amount > 0 })
        require(tools.all { it >= 0 && it !in materials })
        require(experience.isFinite() && experience >= 0.0)
        require(productProbability.isFinite() && productProbability in 0.0..1.0)
        require(coinCost >= 0L)
        require(zeroValueByproducts.all { it in products })
    }
}

/**
 * Prices finite production goals using complete input opportunity costs and recoverable output values.
 * Output values are supplied by the caller: an advertised or seeded guide alone is not sale evidence.
 * No inventory, shop, player or world iteration takes place in this policy.
 *
 * @author lare96
 */
object ProductionEconomics {
    /**
     * A single plan cannot purchase an indefinite training or resale stockpile.
     */
    const val MAX_OPERATIONS = 100
    internal const val MAX_PRODUCTION_OPERATIONS = 10_000

    private const val MAX_RUNECRAFTING_TRAINING_OPERATIONS = 1_000

    internal const val MAX_HIGH_ALCHEMY_OPERATIONS = 500

    internal fun isTiaraBinding(recipe: ProductionRecipe): Boolean {
        if (recipe.skill != SKILL_RUNECRAFTING || !recipe.key.startsWith(BIND_TIARA_KEY)) return false
        val altar = Tiara.BOT_BINDABLE_ALTARS.firstOrNull { recipe.key == "$BIND_TIARA_KEY${it.name}" } ?: return false
        return recipe.products == mapOf(altar.tiara to 1) &&
            recipe.materials == mapOf(Tiara.PLAIN to 1, altar.talisman to 1) && recipe.tools.isEmpty()
    }

    internal fun isHighAlchemy(recipe: ProductionRecipe): Boolean {
        val id = recipe.key.substringAfter("alchemy:HIGH:", "").toIntOrNull() ?: return false
        return recipe.key == "alchemy:HIGH:$id" && recipe.skill == SKILL_MAGIC &&
            recipe.materials[id] == 1 && recipe.tools.isEmpty() && recipe.products.keys == setOf(995)
    }

    internal fun isCrystalKeyAssembly(recipe: ProductionRecipe): Boolean = recipe == MakeCrystalKeyBotScript.recipe

    internal fun operationLimit(skill: Int, training: Boolean): Int =
        if (skill == SKILL_SMITHING) MAX_PRODUCTION_OPERATIONS
        else if (training && skill == SKILL_RUNECRAFTING) MAX_RUNECRAFTING_TRAINING_OPERATIONS else MAX_OPERATIONS

    internal fun operationLimit(recipe: ProductionRecipe, training: Boolean): Int =
        when {
            isHighAlchemy(recipe) -> MAX_HIGH_ALCHEMY_OPERATIONS
            isTiaraBinding(recipe) -> MAX_PRODUCTION_OPERATIONS
            else -> operationLimit(recipe.skill, training)
        }

    /**
     * The affordable complete recipe basket and its immutable per-unit purchase ceilings.
     * Output value is the greater of a real exit and a validated personal use, rather than two cash revenues.
     * Missing tools and native processing fees are fully charged instead of assumed to be free.
     *
     * @author lare96
     */
    data class Quote(
        val operations: Int,
        val maximumCoins: Long,
        val maximumUnitPrices: Map<Int, Long>,
        val inputValue: Long,
        val outputValue: Long,
        val maximumLossPerOperation: Long
    )

    /**
     * Selects the largest useful goal that fits real coins and conservative recipe economics.
     * Input ceilings include the caller's complete opportunity-cost estimate even for already owned inputs.
     * Training can pay for native XP within the existing alchemy allowance; profit requires a positive margin.
     * Zero-XP preparation therefore needs a profitable exit or a separately validated downstream recipe.
     * An optional rejection callback receives the existing failed branch once without repeating the quotation.
     */
    fun quote(
        recipe: ProductionRecipe,
        training: Boolean,
        requestedOperations: Int,
        remainingExperience: Double,
        owned: Map<Int, Long>,
        maximumCoins: Long,
        inputUnitPrices: Map<Int, Long>,
        recoverableOutputPrices: Map<Int, Long>,
        personalUsePrices: Map<Int, Long> = emptyMap(),
        allowLoss: Boolean = false,
        operationLimit: Int = operationLimit(recipe, training),
        rejected: ((Reason) -> Unit)? = null
    ): Quote? {
        fun reject(reason: Reason): Quote? {
            rejected?.invoke(reason)
            return null
        }
        if (requestedOperations < 1 || maximumCoins < 0L || !remainingExperience.isFinite())
            return reject(Reason.INVALID_REQUEST)
        if (training && (recipe.experience <= 0.0 || remainingExperience <= 0.0))
            return reject(Reason.NO_EXPERIENCE)
        val ids = recipe.materials.keys + recipe.tools
        if (ids.any { inputUnitPrices[it] == null || inputUnitPrices.getValue(it) < 1L })
            return reject(Reason.NO_INPUT_PRICE)
        val materialValue = value(recipe.materials, inputUnitPrices) ?: return reject(Reason.INVALID_REQUEST)
        val input = saturatingAdd(materialValue, recipe.coinCost)
        if (input == Long.MAX_VALUE) return reject(Reason.INVALID_REQUEST)
        val usefulOutput = recipe.valuedProducts.keys.associateWith { id ->
            maxOf(recoverableOutputPrices[id] ?: 0L, personalUsePrices[id] ?: 0L)
        }
        val output = ((value(recipe.valuedProducts, usefulOutput, allowMissing = true)
            ?: return reject(Reason.INVALID_REQUEST)) * recipe.productProbability).toLong().coerceAtLeast(0L)
        val permittedLoss = if (training)
            (recipe.experience * AlchemyPolicy.MAX_TRAINING_GP_PER_XP).toLong().coerceAtLeast(0L) else 0L
        if (!allowLoss) {
            if (training) {
                if (input > saturatingAdd(output, permittedLoss)) return reject(Reason.UNECONOMIC)
            } else if (output <= input) return reject(Reason.UNECONOMIC)
        }

        val maximumOperations = operationLimit
        if (maximumOperations !in 1..MAX_PRODUCTION_OPERATIONS ||
            !allowLoss && maximumOperations > operationLimit(recipe, training)) return reject(Reason.INVALID_REQUEST)
        var limit = requestedOperations.coerceAtMost(maximumOperations)
        if (training) limit = minOf(limit,
            ceil(remainingExperience / recipe.experience).coerceIn(1.0, maximumOperations.toDouble()).toInt())
        val toolCost = recipe.tools.fold(0L) { total, id ->
            saturatingAdd(total, if ((owned[id] ?: 0L) > 0L) 0L else inputUnitPrices.getValue(id))
        }
        fun purchaseCost(operations: Int): Long {
            var cost = saturatingAdd(toolCost, saturatingMultiply(recipe.coinCost, operations.toLong()))
            for ((id, amount) in recipe.materials) {
                val missing = (amount.toLong() * operations - (owned[id] ?: 0L).coerceAtLeast(0L)).coerceAtLeast(0L)
                cost = saturatingAdd(cost, saturatingMultiply(missing, inputUnitPrices.getValue(id)))
            }
            return cost
        }
        fun economicallyUseful(operations: Int): Boolean {
            val allowance = saturatingMultiply(saturatingAdd(output, permittedLoss), operations.toLong())
            val materialCost = saturatingMultiply(input, operations.toLong())
            val cost = if (recipe.chargesToolCostsToBatch) saturatingAdd(materialCost, toolCost) else materialCost
            return if (training) cost <= allowance else cost < allowance
        }
        // Affordability is monotone; binary search keeps large batches cheap to quote.
        var operations = 0
        var upper = limit
        while (operations < upper) {
            val candidate = operations + (upper - operations + 1) / 2
            val cost = purchaseCost(candidate)
            if (cost < Long.MAX_VALUE && cost <= maximumCoins) operations = candidate else upper = candidate - 1
        }
        if (operations < 1) return reject(Reason.INSUFFICIENT_COINS)
        if (!allowLoss && !economicallyUseful(operations)) return reject(Reason.UNECONOMIC)
        return Quote(operations, purchaseCost(operations), ids.associateWith { inputUnitPrices.getValue(it) },
            input, output, permittedLoss)
    }

    internal fun value(amounts: Map<Int, Int>, prices: Map<Int, Long>, allowMissing: Boolean = false): Long? {
        var total = 0L
        for ((id, amount) in amounts) {
            val price = prices[id] ?: if (allowMissing) 0L else return null
            if (price < 0L) return null
            val cost = saturatingMultiply(price, amount.toLong())
            if (cost == Long.MAX_VALUE || total > Long.MAX_VALUE - cost) return null
            total += cost
        }
        return total
    }

    internal fun saturatingAdd(first: Long, second: Long): Long =
        if (first > Long.MAX_VALUE - second) Long.MAX_VALUE else first + second

    internal fun saturatingMultiply(first: Long, second: Long): Long =
        if (first != 0L && second > Long.MAX_VALUE / first) Long.MAX_VALUE else first * second
}
