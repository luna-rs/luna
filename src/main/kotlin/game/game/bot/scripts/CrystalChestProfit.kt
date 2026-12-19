package game.bot.scripts

import api.bot.action.BotSupplySources
import game.bot.scripts.trading.TradeBotScript
import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePurpose
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.ProfitGatheringGoal

import engine.bot.economy.BotProductionUses
import game.bot.scripts.MakeCrystalKeyBotScript.Companion.KEY
import game.bot.scripts.MakeCrystalKeyBotScript.Companion.LOOP_HALF
import game.bot.scripts.MakeCrystalKeyBotScript.Companion.TOOTH_HALF
import game.content.crystalChest.CrystalChestDropTable
import io.luna.game.model.mob.bot.Bot
import kotlin.math.ceil

/**
 * Values a chest outing using native reward probabilities, finite input quotes and recoverable proceeds.
 *
 * @author lare96
 */
internal object CrystalChestProfit {
    const val MAX_PURCHASE = 16
    const val MAX_OPENINGS = 56
    private const val MAX_UNFUNDED_OPENINGS = 4
    private const val MAX_UNSOLD_DRAGONSTONES = 8
    private const val UNVERIFIED_GUIDE_FRACTION = 0.25
    private const val UNCUT_DRAGONSTONE = 1631
    private const val COINS = 995
    private val inputs = setOf(KEY, TOOTH_HALF, LOOP_HALF)

    /**
     * One executable shop or native Item Market lot.
     *
     * @author lare96
     */
    data class Purchase(val id: Int, val amount: Int, val unitPrice: Long, val shop: Boolean) {
        val coins get() = unitPrice * amount
    }

    /**
     * Realizable cash and a separate, heavily discounted estimate for unsold loot offered on the market.
     *
     * @author lare96
     */
    private data class Proceeds(val cash: Double, val listingEstimate: Double)

    private fun owned(bot: Bot, id: Int) = ProfitGatheringGoal.physical(bot, id)

    fun allowance(bot: Bot): Long = minOf(BotCashBudget.optionalCoins(bot),
        BotTradeManager.computeBudgetedCoinOffer(bot, BotTradePurpose.BUY)?.item?.amount?.toLong() ?: 0L)

    private fun listingRoom(bot: Bot): Int {
        
        val listed = 0L
        return (MAX_UNSOLD_DRAGONSTONES - owned(bot, UNCUT_DRAGONSTONE) - listed)
            .coerceIn(0L, MAX_UNFUNDED_OPENINGS.toLong()).toInt()
    }

    /**
     * Includes guaranteed coin proceeds and current sale exits. Existing competing stock and commitments
     * are already reflected in native buyer depth. Value the complete expected lot for shop discounts.
     */
    private fun proceeds(bot: Bot, openings: Int): Proceeds {
        val rewards = CrystalChestDropTable.expectedRewards(bot)
        val quantities = rewards.filterKeys { it != COINS }.mapValues { (_, mean) ->
            ceil(mean * openings).toInt().coerceAtLeast(1)
        }
        val recoverable = BotProductionUses.recoverableValues(bot, quantities, operations = 1)
        var cash = 0.0
        var listingEstimate = 0.0
        for ((id, mean) in rewards) {
            if (id == COINS) {
                cash += mean
                listingEstimate += mean
            } else {
                val base = recoverable[id] ?: 0L
                val units = mean * openings
                val market = if (NativeOutputDemand.peakPrice(bot.world, id) <= 0L) 0.0
                else NativeOutputDemand.depth(bot, id).maxOfOrNull { bid ->
                    val available = (bid.quantity.toLong() - BotTradeManager.saleableAmount(bot, id))
                        .coerceAtLeast(0L)
                    val price = bid.unitPrice
                    minOf(units, available.toDouble()) * (price - base).coerceAtLeast(0L)
                } ?: 0.0
                val verified = mean * base + market / openings
                cash += verified
                val discounted = bot.world.economy.getPrice(id) *
                    UNVERIFIED_GUIDE_FRACTION * mean
                listingEstimate += maxOf(verified, discounted)
            }
        }
        return Proceeds(cash, listingEstimate)
    }

    /**
     * Leaves a ten-percent margin. A bot may try a small lot on discounted listing value when cash buyers
     * are absent, provided its previous guaranteed rewards have been sold or used.
     */
    fun profitableOpenings(bot: Bot, id: Int, openings: Int, paidPrices: Map<Int, Long> = emptyMap()): Int {
        if (openings < 1) return 0
        val value = proceeds(bot, openings)
        fun price(item: Int) = paidPrices[item] ?: bot.world.economy.getPrice(item)
        val cost = if (id == KEY) price(KEY).toDouble()
        else price(TOOTH_HALF).toDouble() + price(LOOP_HALF)
        return profitableQuantity(value.cash, value.listingEstimate, cost, openings, listingRoom(bot))
    }

    internal fun profitableQuantity(cash: Double, listingEstimate: Double, unitCost: Double,
                                    requested: Int, listingRoom: Int): Int {
        if (unitCost <= 0.0) return 0
        if (unitCost <= cash * 0.90) return requested
        return if (unitCost <= listingEstimate * 0.90) minOf(requested, listingRoom) else 0
    }

    /**
     * Compares complete keys with a matched pair of halves, credits owned halves once and purchases only
     * the missing stock. Keep the entire basket within the remaining budget and expected margin.
     */
    fun purchase(bot: Bot, maximum: Int, budget: Long, failed: Set<Int>,
                 paidPrices: Map<Int, Long>): Purchase? {
        if (maximum < 1 || budget < 1) return null
        val limit = minOf(maximum, MAX_PURCHASE)
        val market = TradeBotScript.carriedSupply(bot, inputs).groupBy { it.id }
        val shop = BotSupplySources.quotes(bot, inputs, limit)
        if (market.values.all { it.isEmpty() } && shop.isEmpty()) return null
        val value = proceeds(bot, limit)
        val room = listingRoom(bot)
        val pending = emptyMap<Int, Long>()
        val owned = inputs.associateWith { owned(bot, it) }
        val prices = inputs.associateWith { maxOf(1L, bot.world.economy.getPrice(it), paidPrices[it] ?: 0L) }
        fun quote(id: Int, amount: Int): Purchase? {
            if (id in failed || amount < 1 || (pending[id] ?: 0L) > 0L) return null
            val store = shop[id]?.takeIf { it.quantity >= amount && it.maximumUnitPrice <= Int.MAX_VALUE }
                ?.let { Purchase(id, amount, it.maximumUnitPrice, shop = true) }
            var missing = amount.toLong()
            val listed = market[id].orEmpty().filter { it.quantity >= amount }.minByOrNull { it.unitPrice }?.let { Purchase(id, amount, it.unitPrice, shop = false) }
            return listOfNotNull(store, listed).minByOrNull { it.coins }
        }
        var best: Purchase? = null
        var bestScore = Double.NEGATIVE_INFINITY
        fun consider(lot: List<Purchase>, amount: Int, existingCost: Double) {
            if (lot.isEmpty()) return
            val spending = lot.sumOf { it.coins }
            val cost = spending + existingCost
            if (spending > budget) return
            if (profitableQuantity(value.cash, value.listingEstimate, cost / amount, amount, room) < amount) return
            val funded = cost <= value.cash * amount * 0.90
            val proceeds = if (funded) value.cash else value.listingEstimate
            val score = (proceeds * amount - cost) / lot.size / if (funded) 1.0 else 4.0
            if (score <= bestScore) return
            bestScore = score
            best = lot.first()
        }
        for (amount in limit downTo 1) {
            quote(KEY, amount)?.let { consider(listOf(it), amount, 0.0) }
            val teeth = minOf(amount.toLong(), owned.getValue(TOOTH_HALF)).toInt()
            val loops = minOf(amount.toLong(), owned.getValue(LOOP_HALF)).toInt()
            val needed = listOf(TOOTH_HALF to amount - teeth, LOOP_HALF to amount - loops)
                .filter { it.second > 0 }
            val lot = needed.mapNotNull { (id, missing) -> quote(id, missing) }
            if (lot.size == needed.size) {
                val existing = teeth * prices.getValue(TOOTH_HALF).toDouble() + loops * prices.getValue(LOOP_HALF)
                consider(lot, amount, existing)
            }
        }
        return best
    }
}
