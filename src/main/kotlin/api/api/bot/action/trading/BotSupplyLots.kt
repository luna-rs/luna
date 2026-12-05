package api.bot.action.trading

import engine.bot.coordinator.skill.ProductionCatalogue

/**
 * Sizes ordinary market lots for repeatable skilling materials. Recipe levels supply a tier when one is known.
 * Existing bids and nearby ask depth decide how much of a bot's surplus is useful on this visit.
 *
 * @author lare96
 */
internal object BotSupplyLots {
    const val MIN_LOT = 50
    const val MAX_LOT = 10_000

    private val levels by lazy {
        val levels = HashMap<Int, Int>()
        for (entry in ProductionCatalogue.entries) {
            val level = entry.minimumLevel ?: continue
            for (id in entry.inputs + entry.outputs) {
                levels.merge(id, level, ::minOf)
            }
        }
        levels
    }
    private val inputs by lazy { ProductionCatalogue.entries.flatMap { it.inputs }.toSet() }

    fun isSupply(id: Int): Boolean = BotTradeSelection.supplyPriority(id) == 2 || id in inputs

    fun limit(id: Int, price: Long): Int = tierLimit(price, levels[id] ?: 1)

    internal fun tierLimit(price: Long, tier: Int): Int {
        val priceLimit = when {
            price <= 50 -> MAX_LOT
            price <= 100 -> 5_000
            price <= 250 -> 2_000
            price <= 500 -> 1_000
            price <= 2_500 -> 250
            else -> MIN_LOT
        }
        val tierLimit = when {
            tier >= 70 -> 2_000
            tier >= 40 -> 5_000
            else -> MAX_LOT
        }
        return minOf(priceLimit, tierLimit)
    }

    internal fun saleQuantity(surplus: Int, limit: Int, funded: Int, listed: Int): Int {
        val standingDepth = maxOf(MIN_LOT, limit / 5)
        val room = maxOf(funded, standingDepth - listed)
        val amount = minOf(surplus, limit, room)
        return if (amount >= MIN_LOT || funded > 0) amount.coerceAtLeast(0) else 0
    }
}
