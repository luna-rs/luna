package api.bot.action.trading

import engine.bot.coordinator.skill.ProductionCatalogue

/**
 * Sizes ordinary market lots for repeatable skilling materials from expected turnover and actual demand.
 * Existing bids and nearby ask depth decide how much of a bot's surplus is useful on this visit.
 *
 * @author lare96
 */
internal object BotSupplyLots {
    const val MIN_LOT = 50
    private val inputs by lazy { ProductionCatalogue.entries.flatMap { it.inputs }.toSet() }

    fun isSupply(id: Int): Boolean = BotTradeSelection.supplyPriority(id) == 2 || id in inputs

    /**
     * Maximum representable coin payment; actual lot sizes depend on demand, funds and stock.
     */
    fun paymentLimit(price: Long): Int = (Int.MAX_VALUE.toLong() / price.coerceAtLeast(1L)).coerceAtLeast(1L).toInt()

    internal fun saleQuantity(surplus: Int, limit: Int, funded: Int, listed: Int, learned: Int = 0): Int {
        val standingDepth = maxOf(MIN_LOT, funded, learned)
        val room = maxOf(funded, standingDepth - listed)
        val amount = minOf(surplus, limit, room)
        return if (amount >= MIN_LOT || funded > 0) amount.coerceAtLeast(0) else 0
    }
}
