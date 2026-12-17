package engine.player.equipment

import api.predef.*
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.item.economy.ItemPriceData
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.Player
import java.util.Locale
import kotlin.math.floor

/**
 * The "Guide prices" screen of the equipment tab: what each item in the inventory is worth by the world economy's
 * guide prices, and the total.
 *
 * @author cbartram
 */
object PriceChecker {

    /**
     * The virtual button the client's equipment tab button sends.
     */
    const val BUTTON = 20051

    /**
     * One kind of item and its worth.
     *
     * @property item The item, with the amount of every stack of it added up.
     * @property each The guide price of one.
     * @property total The guide value of them all.
     */
    data class Entry(val item: Item, val each: Long, val total: Long)

    /**
     * What a list of items is worth.
     *
     * @property entries Tradeable items in the order they were first seen.
     * @property untradeable Items with no guide price, in the same order.
     * @property total The guide value of every entry.
     */
    data class Valuation(val entries: List<Entry>, val untradeable: List<Item>, val total: Long)

    /**
     * Values [items], adding up stacks of the same item. Coins are worth 1 each.
     *
     * @param price The guide price of one of an item.
     * @param totalPrice The guide value of an item stack.
     */
    fun value(items: Iterable<Item?>, price: (Int) -> Long, totalPrice: (Item) -> Long): Valuation {
        val amounts = LinkedHashMap<Int, Long>()
        for (item in items) {
            if (item == null || item.amount <= 0) continue
            amounts.merge(item.id, item.amount.toLong(), Long::plus)
        }
        val entries = ArrayList<Entry>()
        val untradeable = ArrayList<Item>()
        for ((id, amount) in amounts) {
            val item = Item(id, amount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (!item.itemDef.isTradeable) {
                untradeable += item
            } else {
                entries += Entry(item, price(id), totalPrice(item))
            }
        }
        return Valuation(entries, untradeable, entries.sumOf { it.total })
    }

    /**
     * The journal lines for a valuation: the total first, then one line per item, then the untradeable items.
     */
    fun lines(valuation: Valuation): List<String> {
        val lines = ArrayList<String>()
        if (valuation.entries.isEmpty() && valuation.untradeable.isEmpty()) {
            lines += "Your inventory is empty."
            return lines
        }
        lines += "Your inventory is worth ${grouped(valuation.total)} gp."
        if (valuation.entries.isNotEmpty()) lines += ""
        for (entry in valuation.entries) {
            val def = entry.item.itemDef
            val noted = if (def.isNoted) " (noted)" else ""
            lines += if (entry.item.amount > 1) {
                "${def.name} x${grouped(entry.item.amount.toLong())}$noted: ${grouped(entry.total)} gp " +
                    "(${grouped(entry.each)} each)"
            } else {
                "${def.name}$noted: ${grouped(entry.total)} gp"
            }
        }
        if (valuation.untradeable.isNotEmpty()) {
            lines += ""
            lines += "@dbl@No guide price (untradeable)"
            valuation.untradeable.forEach { lines += it.itemDef.name }
        }
        return lines
    }

    /**
     * The journal that prices [plr]'s inventory.
     */
    fun journal(plr: Player): QuestJournalInterface {
        val journal = QuestJournalInterface("Guide prices")
        lines(value(plr.inventory, ::price, ::totalPrice)).forEach { journal.addLine(it) }
        return journal
    }

    /**
     * The guide price of one of an item, as [WorldEconomy.getRealPrice] gives it, but read the way `::price` reads it:
     * an item the economy has not priced yet gets its initial price without a price record being created for it.
     */
    fun guidePrice(id: Int): Double {
        if (id == 995) return 1.0
        val def = itemDef(id)
        if (!def.isTradeable) return ItemPriceData.computeInitialPrice(id).toDouble()
        val base = def.unnotedId.orElse(id)
        return world.economy.prices[base]?.price ?: ItemPriceData.computeInitialPrice(base).toDouble()
    }

    /**
     * The whole gp guide price of one of an item, as [WorldEconomy.getPrice] gives it.
     */
    fun price(id: Int): Long = floor(guidePrice(id)).toLong()

    /**
     * The whole gp guide value of an item stack, as [WorldEconomy.getTotalPrice] gives it.
     */
    fun totalPrice(item: Item): Long = floor(guidePrice(item.id) * item.amount).toLong()

    /**
     * A number with comma thousands separators, whatever the server's locale.
     */
    fun grouped(amount: Long): String = "%,d".format(Locale.US, amount)
}
