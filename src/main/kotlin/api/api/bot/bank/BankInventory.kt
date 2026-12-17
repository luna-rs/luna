package api.bot.bank

import api.bot.action.BotActionHandler
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * The bot's inventory at an open bank on a trip: what it puts away and what it takes out, by its [TripKit]. It puts away
 * all but the kit, keeping each kit supply up to its fill, then tops the kit up. This is the bot's own inventory, not
 * the bank's contents.
 *
 * It never walks and never runs the script's hooks: getting to the bank is [BankWalk]'s, and the order of the trip,
 * with the script's step before the top-up and its own bank hook, is [BankTrip]'s. The clicks are
 * [api.bot.action.BotBankingActionHandler]'s.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @author TheLining
 */
class BankInventory(private val bot: Bot, private val handler: BotActionHandler) {

    /**
     * How topping up the kit went ([fetch]).
     */
    sealed interface Fetched {

        /**
         * The kit is topped up as far as the bank could.
         */
        data object Done : Fetched

        /**
         * The script was paused or stopped, or the bot must wait before it can use the bank.
         */
        data object Interrupted : Fetched

        /**
         * The bank holds enough of a supply for a use, but the bot couldn't withdraw it.
         */
        data object BankFailed : Fetched

        /**
         * The bank holds too few of [supply] for a use ([Supply.bankCovers]), and the bot can't go on without it.
         */
        class CantHelp(val supply: Supply) : Fetched
    }

    /**
     * Deposits the inventory but for [keep] and the kept supplies of the kit ([Supply.kept]), which stay up to their
     * [Supply.fill] so they aren't banked and taken out again. With no such supplies this deposits as before.
     *
     * @param kit What the bot carries, asked again after depositing since fills that follow the free space have grown.
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     * @return `true` if nothing is left to deposit.
     */
    suspend fun deposit(kit: () -> TripKit?, keep: Set<Int> = emptySet()): Boolean {
        val kept = kit()?.supplies.orEmpty().filter { it.kept }
        if (!handler.banking.depositInventory(keep + kept.flatMap { it.ids })) return false
        for (supply in kit()?.supplies.orEmpty().filter { it.kept }) {
            var excess = supply.carried(bot) - supply.fill
            // An item supply lists its ids in the order the bot takes them from the bank, so the spare it would take
            // last goes first. Food is taken in the bank's own order, so which spare food goes doesn't matter.
            for (id in supply.ids.reversed()) {
                if (excess <= 0) break
                val amount = minOf(excess, bot.inventory.computeAmountForId(id))
                if (amount <= 0 || id in keep) continue
                if (!handler.banking.deposit(Item(id, amount))) return false
                excess -= amount
            }
        }
        return true
    }

    /**
     * Tops up the kit's managed supplies ([Supply.filled]).
     *
     * @param madeFor What the trip was made for, which counts as required for it.
     * @param safe Waits until the bot may use the bank, or says it can't.
     * @param allowed Whether the script may still go on.
     */
    suspend fun fetch(kit: TripKit, madeFor: Set<Supply>, safe: suspend () -> Boolean, allowed: () -> Boolean): Fetched {
        for (supply in kit.supplies) {
            if (!supply.filled) continue
            if (!safe()) return Fetched.Interrupted
            val filled = supply.fetch(bot, handler, allowed)
            if (!allowed()) return Fetched.Interrupted
            if (!filled && (supply.required || supply in madeFor)) {
                if (supply.bankCovers(bot)) return Fetched.BankFailed
                bot.log("The bank has no ${supply.what} for this trip.")
                return Fetched.CantHelp(supply)
            }
        }
        return Fetched.Done
    }
}
