package api.bot.bank

import api.bot.action.BotActionHandler
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * Why a bot of a [api.bot.script.ZonedBotScript] is going to the bank, whether the trip is still worth making, and what
 * the bot puts away and takes out once the bank is open. It never walks: getting to the bank is [BankWalk]'s.
 *
 * How bot banking fits together. This package answers three questions:
 *
 * **What does the bot carry?**
 * - [Supply] is one thing it carries: how much it works with, how much a trip tops it up to and what to do when the
 *   bank has none. [Supplies] names the usual ones.
 * - [TripKit] is a script's list of them.
 *
 * **Why does it go, and what does it do there?**
 * - [BankTrip], this class, holds the trip under way. The script asks for one with a [Reason]: supplies it ran short
 *   of ([Reason.Restock]), a retreat that is made whatever the bank holds ([Reason.Retreat]), room for what it gathered
 *   ([Reason.Space]), or a plain trip. A full inventory starts one by itself ([Reason.FullInventory]). [decide] says
 *   whether it is still worth making. At the open bank [deposit] puts away all but the kit, and [fetch] tops the kit up.
 *
 * **Which bank, and how does it get there?**
 * - [BankChoice] chooses the bank and the booth, within a [BankScope], swayed by the bot's [BankTaste], among the
 *   [BankBuildings].
 * - [BankWalk] takes the bot to an open bank for the zone it works in: the bank it remembers, one it chooses, and the
 *   fallbacks when neither can be reached.
 *
 * Outside this package:
 * - A script says what it carries in its own `tripKit`. A long list has its own file beside the script, as combat's
 *   does in [game.bot.scripts.BotCombatKit].
 * - [api.bot.script.ZonedBotScript] runs the trip in order: it asks this class, has [BankWalk] reach a bank, deposits,
 *   runs the script's step before the top-up (where it may buy or change gear), tops up, runs the script's own bank
 *   hook and walks back. It also counts failed and futile trips.
 * - [api.bot.action.BotBankingActionHandler] does the clicks: it opens banks, deposits and withdraws.
 *   [api.bot.action.BotBankSpace] frees bank slots for bots whose bank is full.
 *
 * @author TheLining
 */
class BankTrip {

    /**
     * Why a trip is made.
     */
    sealed interface Reason {

        /**
         * Asked for without a reason the kit knows, as when the script restocks in its own bank hook.
         */
        data object Plain : Reason

        /**
         * Started because the inventory filled up.
         */
        data object FullInventory : Reason

        /**
         * For supplies the bot ran short of. Only made while the bank holds some of one of them or the bot has
         * something to put away.
         *
         * @property supplies What the trip is meant to get, until it is made or skipped.
         */
        class Restock(val supplies: MutableSet<Supply>) : Reason

        /**
         * The bot must leave: staying is unsafe, or the work is over. Always made.
         *
         * @property why Why the bot leaves, for the log.
         */
        class Retreat(val why: String) : Reason

        /**
         * For room in the inventory or to put away what the bot gathered. Always made.
         */
        data object Space : Reason
    }

    /**
     * How topping up the kit at the bank went ([fetch]).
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
         * The bank holds a supply that the bot couldn't withdraw.
         */
        data object BankFailed : Fetched

        /**
         * The bank holds none of [supply], which the bot can't go on without.
         */
        class CantHelp(val supply: Supply) : Fetched
    }

    /**
     * What [decide] says of the trip under way.
     */
    sealed interface Decision {

        /**
         * The trip is made.
         */
        data object Go : Decision

        /**
         * The bot no longer runs short of what the trip was for, which leaves no reason to make it.
         */
        data object Drop : Decision

        /**
         * The bank holds none of [supplies] and the bot has nothing to put away, so the trip would get it nothing.
         */
        class CantHelp(val supplies: List<Supply>) : Decision
    }

    /**
     * Why the trip under way is made, or `null` when there is none.
     */
    var reason: Reason? = null
        private set

    /**
     * Whether the trip under way was started by a full inventory, so that a resumed one is only made if there is still
     * something to put away. It stays when the trip gains supplies or becomes a space trip.
     */
    var fromFullInventory = false
        private set

    /**
     * A bank visit has begun processing the inventory. A pause may happen after depositing some or all of it, before
     * the script's withdrawal hook runs.
     */
    var restockPending = false
        private set

    /**
     * Whether a trip is under way.
     */
    val active: Boolean get() = reason != null

    /**
     * What a [Reason.Restock] trip is meant to get, or none for any other trip.
     */
    val supplies: Set<Supply> get() = (reason as? Reason.Restock)?.supplies.orEmpty()

    /**
     * How the bank trip log line names the trip under way, or `null` when there is none.
     */
    val label: String?
        get() = when (val r = reason) {
            null -> null
            is Reason.Retreat -> "retreat (${r.why})"
            Reason.Space -> "space"
            else -> "forceBanking"
        }

    /**
     * Asks for a trip, keeping the reason of one already under way.
     */
    fun ask() {
        if (reason == null) reason = Reason.Plain
    }

    /**
     * Asks for a trip for [wanted]. A retreat or space trip is never gated, so supplies asked for during one don't get
     * a say in it.
     */
    fun askFor(wanted: Collection<Supply>) {
        when (val r = reason) {
            is Reason.Retreat, Reason.Space -> {}
            is Reason.Restock -> r.supplies += wanted
            null, Reason.Plain, Reason.FullInventory ->
                reason = if (wanted.isEmpty()) r ?: Reason.Plain else Reason.Restock(LinkedHashSet(wanted))
        }
    }

    /**
     * Turns the trip into a retreat.
     *
     * @return Whether it wasn't one already.
     */
    fun retreat(why: String): Boolean {
        val fresh = reason !is Reason.Retreat
        reason = Reason.Retreat(why)
        return fresh
    }

    /**
     * Turns the trip into a space trip, unless it is a retreat.
     */
    fun forSpace() {
        if (reason !is Reason.Retreat) reason = Reason.Space
    }

    /**
     * Starts a trip because the inventory filled up.
     */
    fun startFromFullInventory() {
        fromFullInventory = true
        reason = Reason.FullInventory
    }

    /**
     * Marks that the bot has begun depositing at the bank, after which the trip is always finished.
     */
    fun depositBegun() {
        restockPending = true
    }

    /**
     * Ends the trip under way, made or skipped.
     */
    fun clear() {
        reason = null
        fromFullInventory = false
        restockPending = false
    }

    /**
     * @return Whether the trip was asked for to get [supply].
     */
    fun isFor(supply: Supply): Boolean = supply in supplies

    /**
     * Forgets the supplies the bot no longer runs short of, as after a pause in which it got some, then says whether
     * the trip is still worth making. A trip whose deposit has begun is always finished.
     *
     * @param kit What the bot carries, or `null` for a script that declares no kit. Only asked for when the bank has to
     * be checked, since most passes have no trip to decide.
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     */
    fun decide(bot: Bot, kit: () -> TripKit?, keep: Set<Int>): Decision {
        val restock = reason as? Reason.Restock
        if (restockPending || restock == null || restock.supplies.isEmpty()) return Decision.Go
        restock.supplies.retainAll { it.isShort(bot) }
        if (restock.supplies.isEmpty()) {
            return if (fromFullInventory || bot.inventory.isFull) Decision.Go else Decision.Drop
        }
        if (!bot.inventory.isFull && !(kit() ?: TripKit.EMPTY).worthTrip(bot, restock.supplies, keep))
            return Decision.CantHelp(restock.supplies.toList())
        return Decision.Go
    }

    /**
     * Deposits the inventory at an open bank but for [keep] and the kept supplies of the kit ([Supply.kept]), which stay
     * up to their [Supply.fill] so they aren't banked and taken out again. With no such supplies this deposits as
     * before.
     *
     * @param kit What the bot carries, asked again after depositing since fills that follow the free space have grown.
     * @return `true` if nothing is left to deposit.
     */
    suspend fun deposit(bot: Bot, handler: BotActionHandler, kit: () -> TripKit?, keep: Set<Int> = emptySet()): Boolean {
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
     * Tops up the kit's managed supplies ([Supply.filled]) at an open bank. A supply the trip was made for counts as
     * required for it.
     *
     * @param safe Waits until the bot may use the bank, or says it can't.
     * @param allowed Whether the script may still go on.
     */
    suspend fun fetch(bot: Bot, handler: BotActionHandler, kit: TripKit, safe: suspend () -> Boolean,
                      allowed: () -> Boolean): Fetched {
        for (supply in kit.supplies) {
            if (!supply.filled) continue
            if (!safe()) return Fetched.Interrupted
            val filled = supply.fetch(bot, handler, allowed)
            if (!allowed()) return Fetched.Interrupted
            if (!filled && (supply.required || isFor(supply))) {
                if (supply.banked(bot) > 0) return Fetched.BankFailed
                bot.log("The bank has no ${supply.what} for this trip.")
                return Fetched.CantHelp(supply)
            }
        }
        return Fetched.Done
    }

    /**
     * Whether an interrupted full-inventory trip has nothing left to do, so a resumed script can skip it. Only a trip
     * that hasn't started depositing, with a kit that covers the whole restock, can tell: supplies the script withdraws
     * itself, and legacy hooks, may restock supplies that this class has no way to check.
     */
    fun nothingLeftOnResume(bot: Bot, kit: TripKit?, keep: Set<Int>): Boolean =
        kit != null && kit.coversRestock && reason !is Reason.Retreat && fromFullInventory && !restockPending &&
            supplies.isEmpty() && !bot.inventory.isFull && !kit.carriesDeposit(bot, keep) &&
            kit.supplies.none { it.isShort(bot) && (it.required || it.banked(bot) > 0) }
}
