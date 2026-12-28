package game.skill.cooking.cookFood

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.isRealBot
import api.predef.cooking
import api.predef.rand
import engine.bot.economy.BotProductionMetrics
import game.skill.cooking.prepareFood.IncompleteFood
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.task.Task

/**
 * Ferments wines in the inventory and bank of a [Player], awarding Cooking experience for successful jugs.
 * Mixing another jug resets the shared inventory and bank timer for this player.
 *
 * @author lare96
 */
class FermentWineTask(val plr: Player) : Task(false, 1) {

    companion object {

        private const val FERMENT_TICKS = 20
        private const val FINISHED_WINE_ID = 1993
        private const val BAD_WINE_ID = 1991

        /**
         * Lost City 377 stat_random(cooking, 48, 352) rounds each term down separately.
         */
        internal fun wineSuccessThreshold(cooking: Int): Int {
            val level = cooking.coerceIn(1, 99)
            return 48 * (99 - level) / 98 + 352 * (level - 1) / 98 + 1
        }

        /**
         * Remaining online ticks for the whole batch, including banked jugs.
         */
        var Player.wineTicksRemaining by Attr.int().persist("wine_ticks_remaining")

        /**
         * Lost City splits the bank into fifteen equal groups and rolls leftover jugs separately.
         */
        internal inline fun successfulJugs(amount: Int, succeeds: () -> Boolean): Int {
            val batchSize = amount / 15
            var good = 0
            if (batchSize > 0) {
                repeat(15) { if (succeeds()) good += batchSize }
            }
            repeat(amount % 15) { if (succeeds()) good++ }
            return good
        }
    }

    /**
     * Restarts fermentation after a successful mix.
     */
    fun resetTimer() {
        plr.wineTicksRemaining = FERMENT_TICKS
    }

    /**
     * Returns the number of successful jugs, or null when the bank needs room for the results.
     */
    private fun fermentBank(threshold: Int): Int? {
        val bank = plr.bank
        val slots = mutableListOf<Int>()
        var total = 0
        // Older deposits may occupy separate dynamic slots alongside a regular stack.
        bank.forIndexedItems { index, item ->
            if (item?.id == IncompleteFood.UNFERMENTED_WINE.id) {
                slots.add(index)
                total += item.amount
            }
        }
        if (total == 0) return 0

        val goodSpace = bank.computeSpaceFor(Item(FINISHED_WINE_ID, total))
        val badSpace = if (threshold < 256) bank.computeSpaceFor(Item(BAD_WINE_ID, total)) else 0
        if (goodSpace == Int.MAX_VALUE || badSpace == Int.MAX_VALUE) return null
        if (total > 1 && goodSpace + badSpace > bank.computeRemainingSize() + slots.size) return null

        val good = if (threshold >= 256) total else successfulJugs(total) { rand(255) < threshold }
        slots.forEach { bank[it] = null }
        if (good > 0) check(bank.add(Item(FINISHED_WINE_ID, good)))
        if (good < total) check(bank.add(Item(BAD_WINE_ID, total - good)))
        recordResults(good, total - good)
        return good
    }

    private fun recordResults(good: Int, bad: Int) {
        if (!plr.isRealBot()) return
        val input = IncompleteFood.UNFERMENTED_WINE.id
        if (good > 0) BotProductionMetrics.recordConversion(input, good.toLong(), FINISHED_WINE_ID, good.toLong())
        if (bad > 0) BotProductionMetrics.recordConversion(input, bad.toLong(), BAD_WINE_ID, bad.toLong())
    }

    override fun execute() {
        if (plr.state == EntityState.INACTIVE) {
            cancel()
            return
        }
        if (plr.wineTicksRemaining > 0 && --plr.wineTicksRemaining > 0) return

        val recipe = IncompleteFood.UNFERMENTED_WINE
        val threshold = wineSuccessThreshold(plr.cooking.level)
        val bankGood = fermentBank(threshold)
        var good = 0
        var bad = 0
        plr.inventory.forIndexedItems { index, item ->
            if (item?.id == recipe.id) {
                if (threshold >= 256 || rand(255) < threshold) {
                    plr.inventory[index] = Item(FINISHED_WINE_ID)
                    good++
                } else {
                    plr.inventory[index] = Item(BAD_WINE_ID)
                    bad++
                }
            }
        }
        recordResults(good, bad)
        val successes = good + (bankGood ?: 0)
        if (successes > 0) plr.cooking.addExperience(recipe.exp * successes)
        if (bankGood != null) cancel()
    }
}
