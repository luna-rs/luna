package api.bot.bank

import api.bot.action.BotActionHandler
import api.bot.script.BotScript.ActionSafety
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * The bot's inventory at an open bank: what it puts away and what it takes out. This is the bot's own inventory, not
 * the bank's contents.
 *
 * On a trip it works by the [TripKit]: it puts away all but the kit, keeping each kit supply up to its fill
 * ([deposit]), then tops the kit up ([fetch]). An order ([BankFetch]) says item by item what goes, and puts it away
 * with the same steps ([putAwayAllBut], [putAwayAll], [putAway]). Either way an item is taken out as a [Supply]
 * ([Supply.fetch]).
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
     * Deposits the inventory but for [keep], the kept supplies of the kit ([Supply.kept]), which stay up to their
     * [Supply.fill] so they aren't banked and taken out again, and up to [coins] coins. With none of these this
     * deposits as before.
     *
     * @param kit What the bot carries, asked again after depositing since fills that follow the free space have grown.
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     * @param coins The most coins the bot keeps, for the fares of its walks. Coins that [keep] or the kit keeps stay as
     * they say. A bank with no slot left for part of the stack takes the whole stack instead.
     * @return `true` if nothing is left to deposit.
     */
    suspend fun deposit(kit: () -> TripKit?, keep: Set<Int> = emptySet(), coins: Int = 0): Boolean {
        val kept = kit()?.supplies.orEmpty().filter { it.kept }
        val held = keep + kept.flatMap { it.ids }
        val keptCoins = if (TripKit.COINS in held) 0 else coins
        if (!putAwayAllBut(if (keptCoins > 0) held + TripKit.COINS else held)) return false
        for (supply in kit()?.supplies.orEmpty().filter { it.kept }) {
            var excess = supply.carried(bot) - supply.fill
            // An item supply lists its ids in the order the bot takes them from the bank, so the spare it would take
            // last goes first. Food is taken in the bank's own order, so which spare food goes doesn't matter.
            for (id in supply.ids.reversed()) {
                if (excess <= 0) break
                val amount = minOf(excess, bot.inventory.computeAmountForId(id))
                if (amount <= 0 || id in keep) continue
                if (!putAway(Item(id, amount))) return false
                excess -= amount
            }
        }
        val spare = bot.inventory.computeAmountForId(TripKit.COINS) - keptCoins
        return keptCoins <= 0 || spare <= 0 || putAway(Item(TripKit.COINS, spare)) || putAwayAll(TripKit.COINS)
    }

    /**
     * Takes [amount] coins from the open bank, for the fares of the walk back to work ([BankTrip]). Nothing is clicked
     * when the bank holds fewer or the inventory has no room for a stack of them.
     *
     * @param allowed Whether the script may still go on.
     * @return `true` if the bot now carries [amount] more coins.
     */
    suspend fun takeCoins(amount: Int, allowed: () -> Boolean): Boolean {
        val room = TripKit.COINS in bot.inventory || bot.inventory.computeRemainingSize() > 0
        if (amount <= 0 || !room || bot.bank.computeAmountForId(TripKit.COINS) < amount || !allowed()) return false
        return handler.banking.withdrawUnnoted(Item(TripKit.COINS, amount), allowed)
    }

    /**
     * Puts away everything the bot carries but [keep]. A bot whose bank has no slot left for it frees some first, if
     * it is one that may ([api.bot.action.BotBankSpace]).
     *
     * @return `true` if nothing but [keep] is left.
     */
    suspend fun putAwayAllBut(keep: Set<Int>): Boolean = handler.banking.depositInventory(keep)

    /**
     * Puts away all the bot carries of [id] and nothing else, the way [putAwayAllBut] puts away everything: a bank
     * with no slot left for it is not waited on, and the bot frees a slot first if it may.
     *
     * @return `true` if the bot carries none of it any more.
     */
    suspend fun putAwayAll(id: Int): Boolean {
        // The deposit below gives up on a bot that isn't left in peace, where a bank click waits for it.
        if (!ActionSafety.NON_COMBAT.await(bot)) return false
        return putAwayAllBut(bot.inventory.mapNotNullTo(HashSet()) { item -> item?.id?.takeIf { it != id } })
    }

    /**
     * Puts away [item]'s amount of what the bot carries of it, with the bank's own click. Part of a stack frees no
     * slot to make up for the one it needs, so a bank with no slot left for it fails this.
     *
     * @return `true` if the requested amount was deposited.
     */
    suspend fun putAway(item: Item): Boolean {
        val before = bot.inventory.computeAmountForId(item.id)
        val amount = minOf(item.amount, before)
        if (amount <= 0) return true
        return handler.banking.deposit(Item(item.id, amount)) &&
            before - bot.inventory.computeAmountForId(item.id) >= amount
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
