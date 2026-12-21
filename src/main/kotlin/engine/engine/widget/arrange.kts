package engine.widget

import api.predef.*
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.ArrangeItemEvent
import io.luna.game.model.item.ItemContainer

/**
 * Allows the player to arrange inventory and bank slots. The bank also moves entries between its tabs, see
 * [io.luna.game.model.item.Bank.arrange].
 */
on(ArrangeItemEvent::class, EventPriority.HIGH) {
    val mode = (insertionMode == 1) // 0 = swap, 1 = insert
    if (widgetId == 5382) {
        if (plr.bank.isOpen) plr.bank.arrange(fromIndex, toIndex, mode)
        return@on
    }
    val itemContainer: ItemContainer? = when (widgetId) {
        3214, 5064, 7423 -> plr.inventory
        else -> null
    }
    if (itemContainer != null && fromIndex in 0 until itemContainer.capacity() && toIndex in 0 until itemContainer.capacity()) {
        if (mode) {
            itemContainer.insert(fromIndex, toIndex)
        } else {
            itemContainer.swap(toIndex, fromIndex)
        }
    }
}