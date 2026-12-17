package api.bot.bank

import api.bot.script.TripKit
import api.bot.script.TripNeed
import io.luna.game.model.mob.bot.Bot

/**
 * Why a bot of a [api.bot.script.ZonedBotScript] is going to the bank, and whether the trip is still worth making.
 *
 * How bot banking fits together:
 * - **What a bot carries.** A script's [TripKit] lists its [TripNeed]s: what each is, how much the bot works with, how
 *   much a trip tops it up to and what to do when the bank has none.
 * - **Why it banks.** The script asks for a trip with a [Reason]: supplies it ran short of ([Reason.Supply]), a retreat
 *   that is made whatever the bank holds ([Reason.Retreat]), room for what it gathered ([Reason.Space]), or a plain
 *   trip. A full inventory starts one by itself ([Reason.FullInventory]). This class holds the trip under way and
 *   [decide]s whether it is still worth making.
 * - **Making the trip.** [api.bot.script.ZonedBotScript] walks to a bank, deposits all but the kit, tops the kit up,
 *   runs the script's own bank hook and walks back. It also counts failed and futile trips.
 * - **Which bank.** [BankChoice] chooses the bank and the booth, within a [BankScope], swayed by the bot's [BankTaste],
 *   among the [BankBuildings].
 * - **Bank clicks.** [api.bot.action.BotBankingActionHandler] opens banks, deposits and withdraws.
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
         * @property needs What the trip is meant to get, until it is made or skipped.
         */
        class Supply(val needs: MutableSet<TripNeed>) : Reason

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
         * The bank holds none of [needs] and the bot has nothing to put away, so the trip would get it nothing.
         */
        class CantHelp(val needs: List<TripNeed>) : Decision
    }

    /**
     * Why the trip under way is made, or `null` when there is none.
     */
    var reason: Reason? = null
        private set

    /**
     * Whether the trip under way was started by a full inventory, so that a resumed one is only made if there is still
     * something to put away. It stays when the trip gains supply needs or becomes a space trip.
     */
    var fromFullInventory = false
        private set

    /**
     * A bank visit has begun processing the inventory. A pause may happen after depositing some or all of it, before
     * the script's withdrawal hook runs.
     */
    var restockPending = false

    /**
     * Whether a trip is under way.
     */
    val active: Boolean get() = reason != null

    /**
     * What a [Reason.Supply] trip is meant to get, or none for any other trip.
     */
    val needs: Set<TripNeed> get() = (reason as? Reason.Supply)?.needs.orEmpty()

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
    fun askFor(wanted: Collection<TripNeed>) {
        when (val r = reason) {
            is Reason.Retreat, Reason.Space -> {}
            is Reason.Supply -> r.needs += wanted
            null, Reason.Plain, Reason.FullInventory ->
                reason = if (wanted.isEmpty()) r ?: Reason.Plain else Reason.Supply(LinkedHashSet(wanted))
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
     * Ends the trip under way, made or skipped.
     */
    fun clear() {
        reason = null
        fromFullInventory = false
        restockPending = false
    }

    /**
     * @return Whether the trip was asked for to get [need].
     */
    fun isFor(need: TripNeed): Boolean = need in needs

    /**
     * Forgets the supplies the bot no longer runs short of, as after a pause in which it got some, then says whether
     * the trip is still worth making. A trip whose deposit has begun is always finished.
     *
     * @param kit What the bot carries, or `null` for a script that declares no kit.
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     */
    fun decide(bot: Bot, kit: TripKit?, keep: Set<Int>): Decision {
        val supply = reason as? Reason.Supply
        if (restockPending || supply == null || supply.needs.isEmpty()) return Decision.Go
        supply.needs.retainAll { it.isShort(bot) }
        if (supply.needs.isEmpty()) return if (fromFullInventory || bot.inventory.isFull) Decision.Go else Decision.Drop
        if (!bot.inventory.isFull && !(kit ?: TripKit.EMPTY).worthTrip(bot, supply.needs, keep))
            return Decision.CantHelp(supply.needs.toList())
        return Decision.Go
    }

    /**
     * Whether an interrupted full-inventory trip has nothing left to do, so a resumed script can skip it. Only a trip
     * that hasn't started depositing, with a kit that covers the whole restock, can tell: needs the script withdraws
     * itself, and legacy hooks, may restock supplies that this class has no way to check.
     */
    fun nothingLeftOnResume(bot: Bot, kit: TripKit?, keep: Set<Int>): Boolean =
        kit != null && kit.coversRestock && reason !is Reason.Retreat && fromFullInventory && !restockPending &&
            needs.isEmpty() && !bot.inventory.isFull && !kit.carriesDeposit(bot, keep) &&
            kit.needs.none { it.isShort(bot) && (it.required || it.banked(bot) > 0) }
}
