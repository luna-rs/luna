package api.bot.action.trading

import api.bot.isRealBot
import api.bot.script.BotScript.ActionSafety
import api.bot.script.ProductionEconomics
import api.predef.ext.totalItemAmount
import engine.controllers.Controllers.inWilderness
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import game.bot.scripts.skills.CraftRuneBotScript.Companion.PURE_ESSENCE
import game.bot.scripts.skills.SpinTextileBotScript.Companion.FLAX
import game.skill.fletching.stringBow.Bow.Companion.BOW_STRING
import game.bot.scripts.skills.CraftRuneBotScript.Companion.RUNE_ESSENCE

/**
 * Schedules additional native gathering against a thin supply of a usable commodity.
 * Only the expected sale surplus counts as incoming market stock.
 *
 * @author lare96
 */
internal object GatheringLiquidity {
    private const val MARKET_TURNOVER_TARGET = ProfitGatheringDemand.NORMAL_QUANTITY * 3
    internal const val FLAX_LOT = 500
    private const val ESSENCE_ASK_BUFFER = 4_096
    const val ESSENCE_WORKING_STOCK = 56
    private const val QUOTE_MILLIS = 5_000L

    /**
     * An extended trip can fill personal stock before producing a finite market lot.
     *
     * @author lare96
     */
    data class Shortage(val multiplier: Int, val ticksPerUnit: Double)

    /**
     * Recent prepared sale depth shared by bot planners on the game thread.
     *
     * @author lare96
     */
    private data class Supply(val room: Int, val price: Long, val hasConsumer: Boolean, val expires: Long)

    private var quotedWorld: World? = null
    private val quotes = HashMap<Int, Supply>()

    private fun healthyDepth(id: Int): Int =
        if (buffered(id)) ESSENCE_ASK_BUFFER else MARKET_TURNOVER_TARGET

    fun available(bot: Bot): Boolean = bot.isRealBot() && !bot.isTemporary

    fun isEssence(id: Int): Boolean = id == RUNE_ESSENCE || id == PURE_ESSENCE

    private fun buffered(id: Int): Boolean = isEssence(id) || id == FLAX || id == BOW_STRING

    internal fun availableRoom(bot: Bot, id: Int, excluding: String? = null): Int =
        (listingRoom(bot, id) - NativeOutputDemand.promised(bot.world, id, System.currentTimeMillis(), excluding))
            .coerceAtLeast(0L).toInt()

    fun workingStock(id: Int): Int = when {
        buffered(id) -> ESSENCE_WORKING_STOCK
        BotTradeSelection.supplyPriority(id) == 2 -> 3 * ProductionEconomics.MAX_OPERATIONS
        else -> ProfitGatheringDemand.NORMAL_QUANTITY
    }

    /**
     * Counts affordable goods physically advertised at native marketplaces.
     */
    fun listingRoom(bot: Bot, id: Int, fresh: Boolean = false): Int = supply(bot, id, fresh)?.room ?: 0

    private fun supply(bot: Bot, id: Int, fresh: Boolean = false): Supply? {
        if (!available(bot)) return null
        val world = bot.world
        if (quotedWorld !== world) {
            quotes.clear()
            quotedWorld = world
        }
        val now = System.currentTimeMillis()
        if (!fresh) quotes[id]?.takeIf { now < it.expires }?.let { return it }
        val guide = BotMerchantValuation.peekGuide(world, id).coerceIn(1L, Int.MAX_VALUE.toLong())
        val ceiling = (guide + maxOf(1L, guide / 4)).coerceAtMost(Int.MAX_VALUE.toLong())
        val traders = NativeOutputDemand.traders(world)
        var seen = BotTradeSelection.supplyPriority(id) > 0
        var advertised = 0L
        for (trader in traders) {
            val goods = trader.profitGatheringSupply(id)
            if (goods != null && goods.price <= ceiling &&
                goods.price * goods.item.amount >= BotTradeManager.MINIMUM_OFFER_VALUE) advertised += goods.item.amount
            if (!seen && trader.profitGatheringPurchase(id) != null) seen = true
        }
        val room = (healthyDepth(id) - advertised).coerceAtLeast(0L).toInt()
        return Supply(room, guide, seen, now + QUOTE_MILLIS).also { quotes[id] = it }
    }

    fun ordinaryOrShortage(bot: Bot, id: Int, ticks: Double, unitCost: Double = 0.0, marketOnly: Boolean = false,
                           personal: Boolean = false, allowShortage: Boolean = true): ProfitGatheringDemand.Quote? {
        if (allowShortage) shortage(bot, id, ticks, unitCost, personal)?.let { return it }
        if (personal) return null
        return ProfitGatheringDemand.quote(bot, id, ticks, unitCost, marketOnly = marketOnly)
    }

    private fun shortage(bot: Bot, id: Int, ticks: Double, cost: Double,
                         personal: Boolean): ProfitGatheringDemand.Quote? {
        if (!ticks.isFinite() || ticks <= 0.0 || !cost.isFinite() || cost < 0.0 ||
            !available(bot) || bot.inWilderness() || !ActionSafety.NON_COMBAT.allows(bot)) return null
        val book = supply(bot, id) ?: return null
        if (!personal && !book.hasConsumer) return null
        val room = book.room
        val multiplier = multiplier(room, healthyDepth(id))
        if (multiplier == 0) return null
        val guide = book.price
        val net = guide - cost
        if (net <= 0.0) return null
        val now = System.currentTimeMillis()
        val available = room - NativeOutputDemand.promised(bot.world, id, now)
        val alreadyOwned = bot.totalItemAmount(id)
        val working = workingStock(id)
        val desired = surplusTarget(working, multiplier, id)
        val saleLot = if (buffered(id)) available.coerceIn(0L, desired.toLong()).toInt()
            else if (available > 0L) desired else 0
        if ((!personal && (saleLot == 0 || alreadyOwned >= working.toLong() + desired)) ||
            personal && saleLot == 0 && alreadyOwned >= working) return null
        return ProfitGatheringDemand.Quote(id, saleLot, guide, net / ticks * multiplier,
            shortage = Shortage(multiplier, ticks))
    }

    internal fun multiplier(room: Int, target: Int): Int = when {
        room <= 0 -> 0
        room >= (target + 1) / 2 -> 3
        else -> 2
    }

    internal fun surplusTarget(workingStock: Int, multiplier: Int, itemId: Int = -1): Int =
        if (itemId == FLAX || itemId == BOW_STRING) FLAX_LOT
        else if (isEssence(itemId))
            maxOf(600 * multiplier, workingStock - workingStock / 2)
        else maxOf(ProfitGatheringDemand.NORMAL_QUANTITY * multiplier, workingStock - workingStock / 2)
}
