
package game.content.seasonalEvents

import api.drops.DropTable
import api.drops.DropTableItem
import api.drops.DropTableItemList
import api.predef.ALWAYS
import io.luna.game.model.Entity
import io.luna.game.model.mob.Mob
import java.time.LocalDate

/**
 * A seasonal drop table that guarantees its configured drops during the final week of each month.
 *
 * Normally preserves the original drop probabilities of [items]. During the final seven calendar
 * days of the month, every configured item uses an [ALWAYS] drop chance while
 * retaining its original item id and quantity.
 *
 * The active drop probabilities are evaluated whenever [computeTable] is called, allowing them
 * to change automatically as the current date enters or leaves the final week of the month.
 *
 * @param items The configured drop items and their normal probabilities.
 * @author lare96
 */
class SeasonalEventDropTable(private val items: DropTableItemList) : DropTable() {

    private val finalWeekItems = items.map { DropTableItem(it.id, it.amount, ALWAYS) }

    override fun computeTable(mob: Mob?, source: Entity?): DropTableItemList {
        val today = LocalDate.now()
        return if (today.lengthOfMonth() - today.dayOfMonth < 7) finalWeekItems else items
    }

    override fun computePossibleItems(): DropTableItemList = items
}
