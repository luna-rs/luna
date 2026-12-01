package game.skill.smithing.smithBar

import api.predef.*
import com.google.common.collect.ArrayListMultimap
import game.skill.smithing.BarType
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.Varp
import io.luna.net.msg.out.WidgetIndexedItemsMessageWriter

/**
 * A [StandardInterface] that builds and represents the Smithing interface.
 *
 * @author lare96
 */
class SmithingInterface(barType: BarType? = null) : StandardInterface(994) {

    /**
     * The bar currently being represented by the interface.
     */
    private var usingBar = barType

    override fun onOpen(player: Player) {

        // First put all items that need to be displayed into the itemMap.
        val itemMap = ArrayListMultimap.create<Int, IndexedItem>()
        val clearSet = HashSet<SmithingTable>()
        for (table in SmithingTable.entries) {
            var added = false
            for (smithItem in table.items) {
                if (smithItem.barType == usingBar) {
                    // The bar of the item matches the bar we're using, add it.
                    itemMap.put(table.widgetId, IndexedItem(table.slotId, smithItem.item))
                    added = true
                }
            }
            if (!added) {
                // We found NO matches for the bar we're using, so we need to clear the widget.
                clearSet.add(table)
            }
        }

        for (entry in itemMap.asMap()) { // Update widgets with correct items.
            player.queue(WidgetIndexedItemsMessageWriter(entry.key, entry.value))
        }
        for (table in clearSet) { // Clear unused widgets.
            player.queue(WidgetIndexedItemsMessageWriter(table.widgetId, IndexedItem(table.slotId, -1, 0)))
        }

        // The cache calls this slot "other" before the server supplies the metal-specific label.
        player.sendText(if (usingBar == BarType.BRONZE) "Bronze wire" else "other", 1096)

        // Varps to make the interface work.
        val barAmount = player.inventory.computeAmountForId(usingBar!!.id)
        player.sendVarp(Varp(210, barAmount))
        player.sendVarp(Varp(211, player.smithing.level))
        player.sendVarp(Varp(262, 1)) // Enable oil lamp.
    }
}