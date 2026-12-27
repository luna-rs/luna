package api.drops

import api.predef.*
import io.luna.game.model.Entity
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob

/**
 * Represents a drop table with a fixed chance to roll for item drops. This is the base class for all drop table types
 * and ensures immutability for safe reuse across NPCs or drop sources.
 *
 * Drop tables can include:
 * - Always-dropped items.
 * - Probabilistic drops calculated using rational odds.
 *
 * Subclasses determine how the drop table is computed dynamically based on the context.
 *
 * @author lare96
 */
abstract class DropTable(internal val chance: Double = ALWAYS) : Iterable<DropTableItem> {

    /**
     * Rolls on the drop table based on the provided context, which is `null` if nobody is known to get the items.
     *
     * @param mob The NPC that died for a kill, and otherwise the player who gets the items.
     * @param source The killer for a kill, and otherwise what the items come from, such as a chest.
     * @return A mutable list of all items successfully rolled from the drop table.
     */
   open fun roll(mob: Mob?, source: Entity?): MutableList<Item> {
        val allItems = mutableListOf<Item>()
        if (rand(chance) && canRollOnTable(mob, source)) {
            val items = computeTable(mob, source).filterNot {
                val alwaysDrop = it.chance >= 1.0
                if (alwaysDrop) {
                    val alwaysItem = it.toItem()
                    if (alwaysItem != null) {
                        allItems += alwaysItem
                    }
                }
                alwaysDrop
            }
            val pickedItem = rollOnTable(items)
            if (pickedItem != null) {
                allItems += pickedItem
            }
            return allItems
        }
        return allItems
    }

    /**
     * Performs the core drop logic for probabilistic items, creating a rational table that may include empty slots to
     * simulate odds.
     */
    private fun rollOnTable(items: DropTableItemList): Item? {
        return when {
            items.isEmpty() -> null
            items.size == 1 -> {
                val item = items.first()
                if (rand(item.chance)) item.toItem() else null
            }

            else -> ProbabilityTable(items.map { it.chance to it }).roll()?.toItem()
        }
    }

    /**
     * Determines if the drop table is eligible for rolling based on the external context. This is independent of
     * the [chance] roll. Override this for dynamic eligibility logic.
     */
    open fun canRollOnTable(mob: Mob?, source: Entity?): Boolean {
        return true
    }

    /**
     * Dynamically computes the drop list that will be evaluated for this instance.
     */
    abstract fun computeTable(mob: Mob?, source: Entity?): DropTableItemList

    /**
     * Returns all potential drops regardless of context (used for previewing drop tables).
     */
    abstract fun computePossibleItems(): DropTableItemList

    override fun iterator(): Iterator<DropTableItem> = computePossibleItems().iterator()
}