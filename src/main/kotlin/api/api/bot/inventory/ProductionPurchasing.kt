package api.bot.inventory

import api.bot.action.sourcesForStock
import api.bot.action.stockForms
import api.bot.action.stockIdFor
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * Plans how much of each startup production supply a bot should hold for one carried batch.
 *
 * Only the calculation lives here. [api.bot.script.InventoryBotScript] still buys the recipe minimum first, then asks
 * for these targets and tops up to them within the same startup deadline. Sessions that don't plan through
 * `productionWithdraw` get no targets, so legacy withdrawal lists keep their exact quantities.
 *
 * @author TheLining
 */
internal object ProductionPurchasing {

    /** The most operations one startup batch plans for. */
    private const val MAX_OPERATIONS = 1_000

    /** The stock target for a material with no wanted-item definition. */
    private const val DEFAULT_STOCK_TARGET = 1_000

    /**
     * Plans balanced recipe quantities using real stackability and one reserved currency slot. Tools stay at one
     * copy; stock targets, carried capacity, accessible shop stock and actual currency balances limit each batch.
     * Native purchases recheck the quotes after travel.
     *
     * @param items The startup supplies: each tool once, then the materials for one operation.
     * @param tools The ids in [items] that are tools.
     * @return The total amount of each item to hold, owned supplies included; at least one operation's worth.
     */
    fun targets(bot: Bot, items: List<Item>, tools: Set<Int>): Map<Int, Int> {
        val materials = items.filterNot { it.id in tools }
        var operations = 1
        var limit = minOf(capacityLimit(bot, materials, tools.size), stockLimit(bot, materials)).coerceAtLeast(1)
        while (operations < limit) {
            val candidate = operations + (limit - operations + 1) / 2
            if (affordable(bot, materials, candidate)) operations = candidate else limit = candidate - 1
        }
        return items.associate { item -> item.id to
            if (item.id in tools) 1 else (item.amount.toLong() * operations).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
    }

    /**
     * Operations that fit a full inventory, less one currency slot, the tools, and one slot per stackable material.
     */
    private fun capacityLimit(bot: Bot, materials: List<Item>, toolSlots: Int): Int {
        val stackedSlots = materials.count { it.itemDef.isStackable }
        val looseSlots = materials.filterNot { it.itemDef.isStackable }.sumOf { it.amount.toLong() }
        val availableSlots = (bot.inventory.capacity() - 1 - toolSlots - stackedSlots).coerceAtLeast(0)
        return if (looseSlots == 0L) MAX_OPERATIONS
        else (availableSlots / looseSlots).coerceAtMost(MAX_OPERATIONS.toLong()).toInt()
    }

    /**
     * Operations allowed by the scarcest material's wanted-item target, never below one.
     */
    private fun stockLimit(bot: Bot, materials: List<Item>): Int = materials.minOfOrNull { item ->
        val target = bot.preferences.getWantedItem(item.id)?.target()?.coerceAtLeast(item.amount) ?: DEFAULT_STOCK_TARGET
        (target / item.amount).coerceAtLeast(1)
    } ?: 1

    /**
     * Non-dynamic stock in the bank and inventory, in either physical form.
     */
    private fun ownedAmount(bot: Bot, id: Int): Long = stockForms(id).sumOf { stockId ->
        bot.bank.computeNonDynamicAmountForId(stockId).toLong() + bot.inventory.computeNonDynamicAmountForId(stockId)
    }

    /**
     * Whether shops with an NPC seller can supply what [operations] still lack, coin shops first and then the
     * cheapest, with each currency's total cost within what the bot owns of it.
     */
    private fun affordable(bot: Bot, materials: List<Item>, operations: Int): Boolean {
        val costs = HashMap<Int, Long>()
        for (item in materials) {
            var missing = (item.amount.toLong() * operations - ownedAmount(bot, item.id)).coerceAtLeast(0)
            if (missing == 0L) continue
            val shops = bot.world.shops.sourcesForStock(item.id).asSequence().filter { it.npcSellers.isNotEmpty() }
                .map { shop -> shop to shop.stockIdFor(item.id) }
                .filter { (shop, stockId) -> shop.items.computeAmountForId(stockId) > 0 }
                .sortedWith(compareBy({ it.first.currency.id != 995 },
                    { (shop, stockId) -> shop.computeBuyValue(stockId, 1).orElse(Int.MAX_VALUE) }))
            for ((shop, stockId) in shops) {
                val amount = minOf(missing, shop.items.computeAmountForId(stockId).toLong()).toInt()
                val quote = shop.computeBuyValue(stockId, amount).orElse(-1)
                if (quote < 0) continue
                val currency = shop.currency.id
                val cost = (costs[currency] ?: 0L) + quote
                if (cost > ownedAmount(bot, currency)) return false
                costs[currency] = cost
                missing -= amount
                if (missing == 0L) break
            }
            if (missing > 0) return false
        }
        return true
    }
}
