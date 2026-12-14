package game.player.command

import api.drops.DropTable
import api.drops.GenericDropTables
import api.drops.MergedDropTable
import api.drops.SimpleDropTable
import engine.combat.drops.StaticNpcDropRoll
import kotlin.math.roundToLong

/**
 * Works out how often each item in a drop table drops, for `::drops`.
 *
 * @author cbartram
 */
object DropRates {

    /**
     * One row of `::drops`: item [id] in an [amount] range, or a whole sub-table named [table] (with [id] -1), and
     * the [chance] per kill from 0 to 1.
     */
    data class Rate(val id: Int, val amount: IntRange, val chance: Double, val table: String? = null)

    /**
     * Names for the shared tables that pick one of several item lists per roll, keyed by every item they can give. A
     * table that cannot be built, because an item it names is missing, is left out and shows as a special table.
     */
    private val TABLE_NAMES: Map<Set<Int>, String> by lazy {
        listOf<Pair<() -> DropTable, String>>(
            { GenericDropTables.gemDropTable() } to "Gem drop table",
            { GenericDropTables.rareDropTable() } to "Rare drop table",
            { GenericDropTables.megaRareDropTable() } to "Mega rare drop table",
            { GenericDropTables.generalSeedDropTable() } to "Seed drop table"
        ).mapNotNull { (create, name) -> runCatching { itemIds(create()) to name }.getOrNull() }.toMap()
    }

    /**
     * The chance per kill of every row in [table]. Plain tables are listed item by item: items with a chance of 1 or
     * more drop whenever their table rolls, and the others share one roll the way [DropTable.roll] does (a lone item
     * rolls its own chance, and several items are scaled down when their chances add up to more than 1). Tables that
     * pick one of several item lists per roll, such as the rare drop table, are one row with the chance of rolling
     * them. Tables that only roll for some players or NPCs are counted as if they always may.
     */
    fun of(table: DropTable): List<Rate> = collect(table, 1.0)

    /**
     * Formats [chance] as `Always` or `1/N`.
     */
    fun format(chance: Double): String = when {
        chance >= 0.995 -> "Always"
        chance <= 0.0 -> "Never"
        else -> "1/${(1.0 / chance).roundToLong()}"
    }

    private fun collect(table: DropTable, outer: Double): List<Rate> {
        val tableChance = outer * table.chance.coerceIn(0.0, 1.0)
        return when (table) {
            is MergedDropTable -> table.tableList.flatMap { collect(it, tableChance) }
            is SimpleDropTable, is StaticNpcDropRoll -> items(table, tableChance)
            else -> listOf(Rate(-1, 0..0, tableChance, TABLE_NAMES[itemIds(table)] ?: "Special drop table"))
        }
    }

    private fun items(table: DropTable, tableChance: Double): List<Rate> {
        val items = table.computePossibleItems()
        val rolled = items.filter { it.chance < 1.0 }
        val total = rolled.sumOf { it.chance }
        return items.filterNot { it.isNothing() }.map {
            val chance = when {
                it.chance >= 1.0 -> tableChance
                rolled.size == 1 -> tableChance * it.chance
                else -> tableChance * it.chance / maxOf(1.0, total)
            }
            Rate(it.id, it.amount, chance)
        }
    }

    private fun itemIds(table: DropTable) = table.computePossibleItems().map { it.id }.toSet()
}
