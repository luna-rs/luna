package api.bot.action.trading

import api.bot.isRealBot
import api.predef.ext.totalItemAmount
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WantedItemDefinition.WantedItemTag
import io.luna.game.model.mob.bot.Bot

/**
 * Keeps one tenth of coin wealth available across shop and direct purchases.
 *
 * @author lare96
 */
object BotCashBudget {
    private const val COINS = 995

    /**
     * A direct trade adds its own staged coins back before evaluating the proposed payment.
     */
    fun optionalCoins(bot: Bot, stagedCoins: Long = 0L): Long {
        if (!applies(bot)) return Long.MAX_VALUE
        val cash = bot.inventory.computeNonDynamicAmountForId(COINS).toLong() +
            bot.bank.computeNonDynamicAmountForId(COINS) + stagedCoins
        return afterReserve(cash, 0L)
    }

    internal fun afterReserve(cash: Long, market: Long): Long {
        val wealth = cash + market
        val reserve = wealth / 10 + if (wealth % 10 == 0L) 0 else 1
        return (cash - reserve).coerceAtLeast(0L)
    }

    /**
     * The floor may fund the minimum urgent food or one missing working tool.
     */
    fun allowsPurchase(bot: Bot, id: Int, quantity: Int, cost: Long, stagedCoins: Long = 0L): Boolean =
        cost <= optionalCoins(bot, stagedCoins) || quantity in 1..essentialQuantity(bot, id)

    internal fun allowsTrade(bot: Bot, items: Map<Int, Int>, stagedCoins: Long): Boolean =
        stagedCoins <= optionalCoins(bot, stagedCoins) ||
            items.entries.singleOrNull()?.let { it.value in 1..essentialQuantity(bot, it.key) } == true

    internal fun essentialQuantity(bot: Bot, id: Int): Int {
        val base = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)
        val food = BotFoodDemand.demand(bot, base)
        if (food != null) return (food.min() - bot.totalItemAmount(base)).coerceAtLeast(0)
        val need = BotGearDemand.forItem(bot, base)
        val tool = need?.key?.startsWith("tool:") == true ||
            bot.preferences.getWantedItem(base)?.tags?.contains(WantedItemTag.TOOL) == true
        return if (tool && bot.totalItemAmount(base) == 0 &&
            !BotTradeBuyingPolicy.hasWorkingEquipmentAlternative(bot, base) &&
            (need == null || BotGearDemand.deficit(bot, base) > 0)) 1 else 0
    }

    private fun applies(bot: Bot): Boolean = bot.isRealBot() && !bot.isTemporary
}
