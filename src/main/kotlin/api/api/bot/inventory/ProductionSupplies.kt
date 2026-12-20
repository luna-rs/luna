package api.bot.inventory

import api.bot.action.SUPPLY_TRIP_TIMEOUT
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Checks and obtains the supplies an ordinary production session needs before it starts: each tool once and one
 * operation's materials.
 *
 * A supply counts when the inventory and bank together hold enough of its exact item id. Equipped and noted copies
 * don't count. That is narrower than [ProductionPurchasing], which counts both note forms when it plans a batch, and
 * than the item tracker the script checks after acquisition.
 *
 * Shopping, travel and banking stay in the shop handler. Which path a session takes, and what a missing minimum means,
 * stays with [api.bot.script.InventoryBotScript].
 *
 * @author TheLining
 */
internal object ProductionSupplies {

    /**
     * The production script's startup state, as [obtain] reads and writes it.
     */
    interface Session {

        /**
         * When the acquisition window closes, in epoch milliseconds, or 0 when no window is open. The script saves it
         * as `startup_supply_deadline`, so a paused or restored session keeps its original window.
         */
        var deadline: Long

        fun isPaused(): Boolean

        /**
         * Waits for the script's action safety. `false` when the bot can't act.
         */
        suspend fun awaitActionSafety(): Boolean
    }

    /**
     * @return Whether the inventory and bank hold every item in [items].
     */
    fun hasMinimums(bot: Bot, items: List<Item>): Boolean = items.all { owned(bot, it.id) >= it.amount }

    /**
     * Secures every recipe minimum before any optional batch purchase. One deadline covers both: it opens on the first
     * attempt and closes once the minimum is held and the session isn't paused. Limited funds, shop stock or a top-up
     * timeout never discard a usable partial batch. The result is read from the stock afterwards, not from the shop
     * handler's answer.
     *
     * The two shop calls stay separate. The minimum uses the deadline-bound production call, which buys within a share
     * of the bot's coins at quoted prices and stops at the deadline. The top-up uses the ordinary call, which has no coin
     * cap and its own timeout, so it runs only inside what is left of the window.
     *
     * @param items The startup supplies: each tool once, then one operation's materials.
     * @param targets The total amount of each item to hold. Planned only once the minimum is held, so it reads the
     * stock and coins the minimum trip left. `null` buys the minimum alone.
     * @return Whether the minimum is held.
     */
    suspend fun obtain(bot: Bot, items: List<Item>, session: Session,
                       targets: (() -> Map<Int, Int>)? = null): Boolean {
        val minimums = items.associate { it.id to it.amount }
        if (session.deadline == 0L) session.deadline = System.currentTimeMillis() + SUPPLY_TRIP_TIMEOUT.inWholeMilliseconds
        if (!stocked(bot, minimums) && session.awaitActionSafety()) {
            bot.actionHandler.shop.obtainWantedItems(minimums, session.deadline)
        }
        val purchases = if (stocked(bot, minimums)) targets?.invoke() else null
        if (!session.isPaused() && purchases != null && !stocked(bot, purchases) && session.awaitActionSafety()) {
            val remaining = session.deadline - System.currentTimeMillis()
            if (remaining > 0L) withTimeoutOrNull(remaining) { bot.actionHandler.shop.obtainWantedItems(purchases) }
        }
        if (stocked(bot, minimums) && !session.isPaused()) session.deadline = 0L
        return stocked(bot, minimums)
    }

    private fun stocked(bot: Bot, required: Map<Int, Int>): Boolean =
        required.all { (id, amount) -> owned(bot, id) >= amount }

    private fun owned(bot: Bot, id: Int): Long =
        bot.bank.computeAmountForId(id).toLong() + bot.inventory.computeAmountForId(id)
}
