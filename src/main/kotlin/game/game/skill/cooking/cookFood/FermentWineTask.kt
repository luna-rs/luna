package game.skill.cooking.cookFood

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.isRealBot
import api.predef.cooking
import engine.bot.economy.BotProductionMetrics
import game.skill.cooking.prepareFood.IncompleteFood
import io.luna.game.model.EntityState
import io.luna.game.model.item.DynamicItem
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.task.Task

/**
 * Ferments wines in the inventory and bank of a [Player], awarding Cooking experience for each jug.
 * Newly mixed wines use their own persisted twenty-tick timer. Jugs whose timers were lost to older
 * deposits are ready to finish on the first tick.
 *
 * @author lare96
 */
class FermentWineTask(val plr: Player) : Task(false, 1) {

    companion object {

        private const val FERMENT_TICKS = 20
        private const val FINISHED_WINE_ID = 1993

        /**
         * How many ticks this wine has been fermenting for.
         */
        var DynamicItem.wineFermentCounter by Attr.int().persist("wine_ferment_counter")
    }

    /**
     * Advances the wine in [container] at [index], returning whether fermentation is still pending.
     */
    private fun advanceWine(item: Item?, container: ItemContainer, index: Int): Boolean {
        val recipe = IncompleteFood.UNFERMENTED_WINE
        if (item?.id != recipe.id) return false

        if (item is DynamicItem && item.wineFermentCounter < FERMENT_TICKS) {
            item.wineFermentCounter++
            if (item.wineFermentCounter < FERMENT_TICKS) return true
        }

        val wine = Item(FINISHED_WINE_ID, item.amount)
        when (container.computeSpaceFor(wine)) {
            Int.MAX_VALUE -> return true
            0 -> {
                if (!container.add(wine)) return true
                container[index] = null
            }
            // Reuse the original slot for a new bank stack or a loose inventory jug.
            else -> container[index] = wine
        }

        if (plr.isRealBot()) {
            BotProductionMetrics.recordConversion(recipe.id, item.amount.toLong(), wine.id, wine.amount.toLong())
        }
        plr.cooking.addExperience(recipe.exp * item.amount)
        return false
    }

    override fun execute() {
        if (plr.state == EntityState.INACTIVE) {
            cancel()
            return
        }
        var cancel = true
        plr.inventory.forIndexedItems { index, item ->
            if (advanceWine(item, plr.inventory, index)) {
                cancel = false
            }
        }
        plr.bank.forIndexedItems { index, item ->
            if (advanceWine(item, plr.bank, index)) {
                cancel = false
            }
        }
        if (cancel) {
            // Wine is done fermenting.
            cancel()
        }
    }
}
