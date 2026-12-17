package engine.trade

import io.luna.game.model.item.Item

/**
 * Displays a matching loose batch for notes in the other offer. Supply is consumed only in the native trade settlement.
 *
 * @author lare96
 */
internal class TradeNoteExchange(val essence: Item) {
    init {
        require(essence.amount in 1..28 && !essence.isDynamic && !essence.itemDef.isStackable)
    }

    val noteId = essence.itemDef.notedId.orElseThrow()
    val displayedItems = List(essence.amount) { essence.withAmount(1) }

    fun remainingPayment(offered: Iterable<Item?>): List<Item>? {
        val items = offered.filterNotNull()
        val notes = items.singleOrNull { it.id == noteId } ?: return null
        if (notes.isDynamic || notes.amount < essence.amount) return null
        return items.mapNotNull { item ->
            if (item !== notes) item
            else (item.amount - essence.amount).takeIf { it > 0 }?.let(item::withAmount)
        }
    }
}
