package game.skill.farming

import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * The revision 377 basket and sack item variants. Each variant stores one kind of produce.
 *
 * @author lare96
 */
enum class ProduceContainer(val emptyId: Int, val produceId: Int, private val firstFilledId: Int, val limit: Int) {
    APPLES(5376, 1955, 5378, 5),
    ORANGES(5376, 2108, 5388, 5),
    STRAWBERRIES(5376, 5504, 5398, 5),
    BANANAS(5376, 1963, 5408, 5),
    TOMATOES(5376, 1982, 5960, 5),
    POTATOES(5418, 1942, 5420, 10),
    ONIONS(5418, 1957, 5440, 10),
    CABBAGES(5418, 1965, 5460, 10);

    val fullId: Int get() = itemId(limit)

    /**
     * Gets the unnoted container item id for this amount of produce.
     */
    fun itemId(amount: Int): Int = if (amount == 0) emptyId else firstFilledId + (amount - 1) * 2

    /**
     * Fills the clicked container from loose produce. Using a piece of produce directly adds that piece only.
     */
    fun fill(plr: Player, slot: Int, amount: Int, produceSlot: Int? = null) {
        val inventory = plr.inventory
        if (!inventory.contains(slot, itemId(amount))) return
        if (amount == limit) {
            plr.sendMessage("It's already full.")
            return
        }

        val added = if (produceSlot == null) {
            minOf(limit - amount, inventory.computeAmountForId(produceId))
        } else {
            1
        }
        if (added == 0) {
            plr.sendMessage("You have none of that produce to put in here.")
            return
        }
        val produce = Item(produceId, added)
        inventory.startBulkUpdate()
        try {
            val removed = if (produceSlot == null) {
                inventory.remove(produce)
            } else {
                inventory.removeFromIndex(produceSlot, produce)
            }
            if (removed) {
                inventory[slot] = Item(itemId(amount + added))
            }
        } finally {
            inventory.finishBulkUpdate()
        }
    }

    /**
     * Takes one piece out of the clicked container, leaving it in place if there is no room.
     */
    fun removeOne(plr: Player, slot: Int, amount: Int) {
        val inventory = plr.inventory
        if (!inventory.contains(slot, itemId(amount))) return
        val produce = Item(produceId)
        if (!inventory.hasSpaceFor(produce)) {
            plr.sendMessage("You need a free inventory slot to take one out.")
            return
        }
        inventory.startBulkUpdate()
        try {
            if (inventory.add(produce)) {
                inventory[slot] = Item(itemId(amount - 1))
            }
        } finally {
            inventory.finishBulkUpdate()
        }
    }

    companion object {
        const val BASKET = 5376
        const val SACK = 5418
        private val byContainer = entries.groupBy { it.emptyId }
            .mapValues { (_, crops) -> crops.associateBy { it.produceId } }

        /**
         * Fills an empty container with the first eligible type of loose produce in inventory order.
         */
        fun fillEmpty(plr: Player, slot: Int, emptyId: Int) {
            val eligible = byContainer.getValue(emptyId)
            val produce = plr.inventory.firstNotNullOfOrNull { item -> eligible[item?.id] }
            if (produce == null) {
                val kind = if (emptyId == BASKET) "fruit" else "vegetables"
                plr.sendMessage("You have no $kind to put in here.")
                return
            }
            produce.fill(plr, slot, 0)
        }
    }
}
