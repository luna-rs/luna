package api.bot.bank

import api.bot.action.BotActionHandler
import api.bot.action.BotJungleCure
import api.bot.script.BotScript.ActionSafety
import api.bot.zone.SubZone
import api.bot.zone.Zone
import engine.controllers.Controllers.inWilderness
import game.player.item.consume.food.Food
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * The bank trips of a bot's [api.bot.script.ZonedBotScript]: why a trip is made, whether it is still worth making, and
 * the trip itself, run in order. Getting to the bank is [BankWalk]'s.
 *
 * How bot banking fits together. This package answers three questions:
 *
 * **What does the bot carry?**
 * - [Supply] is one thing it carries: how much it works with, how much a trip tops it up to and what to do when the
 *   bank has none. [Supplies] names the usual ones.
 * - [TripKit] is a script's list of them.
 *
 * **Why does it go, and what does it do there?**
 * - [BankTrip], this class, in four parts:
 *   - The trip under way. The script asks for one with a [Reason]: supplies it ran short of ([Reason.Restock]), a
 *     retreat that is made whatever the bank holds ([Reason.Retreat]), room for what it gathered ([Reason.Space]), or
 *     a plain trip. A full inventory starts one by itself ([Reason.FullInventory]).
 *   - Running it. [pass] makes a trip asked for while the bot works: it says whether the trip is still worth making,
 *     has [BankWalk] reach a bank, puts away all but the kit, runs the script's step before the top-up (where it may
 *     buy or change gear), tops the kit up and runs the script's own bank hook. [first] makes the first trip of a
 *     session, before the bot has chosen a zone, at the nearest bank, with the same steps at the bank. [resumes] says
 *     whether a trip a pause cut short is still worth carrying on. The script answers through [Script]: its kit and
 *     its bank hooks.
 *   - The steps at the bank: [decide], [deposit] and [topUp].
 *   - The counts: attempts that failed and trips made with no work in between, which end the script after too many
 *     in a row.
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
 * - [api.bot.script.ZonedBotScript] says when the bot banks and what its hooks do, and walks back to its zone after a
 *   trip.
 * - [api.bot.action.BotBankingActionHandler] does the clicks: it opens banks, deposits and withdraws.
 *   [api.bot.action.BotBankSpace] frees bank slots for bots whose bank is full.
 *
 * @param bot The bot that makes the trips.
 * @param script The script the trips are for.
 * @author TheLining
 */
class BankTrip(private val bot: Bot, private val script: Script) {

    companion object {

        /**
         * How many bank trips in a row, each with no work done since the one before, end a script.
         */
        const val MAX_FUTILE_BANK_TRIPS = 3

        /**
         * How many bank attempts in a row that fail outright end a script.
         */
        const val MAX_FAILED_BANK_ATTEMPTS = 5
    }

    /**
     * What a trip asks of the script it is made for. [api.bot.script.ZonedBotScript] answers with its kit and its bank
     * hooks of the same names.
     */
    interface Script {

        /**
         * What the bot carries for its work, or `null` for a script that declares no kit.
         */
        fun kit(): TripKit?

        /**
         * Whether the script lets the trip go ahead now.
         */
        suspend fun onBankRequested(initial: Boolean): Boolean

        /**
         * The script's step at the open bank before the kit is topped up. `false` skips the rest of the visit.
         */
        suspend fun beforeKitTopUp(initial: Boolean): Boolean

        /**
         * The script's own bank hook, after the top-up.
         */
        suspend fun onBankOpen(initial: Boolean)

        /**
         * What the script does when the bank has none of a supply it can't go on without.
         */
        suspend fun onBankCantHelp(supply: Supply)

        /**
         * The zone whose banks the bot uses for work in [zone].
         */
        fun bankParent(zone: SubZone): Zone

        /**
         * What the bot may have noted by a merchant in the Wilderness instead of banking.
         */
        fun wildernessNotingItems(): Set<Int>

        /**
         * Whether the trip puts the inventory away at the bank.
         */
        val depositsInventory: Boolean

        /**
         * Whether the script may act right now, by [safety] or by its own.
         */
        fun isSafe(safety: ActionSafety? = null): Boolean

        /**
         * Waits until the script may act, by [safety] or by its own, or says it can't.
         */
        suspend fun awaitSafe(safety: ActionSafety? = null): Boolean

        /**
         * Whether the script is neither paused nor stopped.
         */
        val going: Boolean

        /**
         * Ends the script.
         */
        fun stop()
    }

    /**
     * How one pass of a trip went ([pass]).
     */
    sealed interface Pass {

        /**
         * No trip is asked for.
         */
        data object NoTrip : Pass

        /**
         * A merchant in the Wilderness noted the load instead, so the bot goes back to work without banking.
         */
        data object Noted : Pass

        /**
         * The trip is made: the bot leaves the bank with its kit.
         */
        data object Made : Pass

        /**
         * Not made on this pass: it waits for the next, it was called off, or it ended the script.
         */
        data object NotMade : Pass
    }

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

    // The trip under way.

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


    // Running the trip.

    /**
     * How the bot gets to an open bank, and the bank it remembers.
     */
    val walk = BankWalk(bot, allowed = { script.isSafe() }, safe = { script.awaitSafe() })

    private val handler: BotActionHandler = bot.actionHandler

    /**
     * The first trip of a session, before the bot has chosen a zone to work in. It is made when the script asks for one
     * or a required supply that the kit tops up is short, and only if the bank can help, at the nearest bank.
     *
     * @param zones The candidate zones.
     * @return `false` if the script ends here.
     */
    suspend fun first(zones: List<SubZone>): Boolean {
        bot.log("Starting initial banking.")
        val bankRequested = script.onBankRequested(true)
        if (!script.awaitSafe()) return false
        val kit = script.kit()
        val short = kit?.short(bot).orEmpty()
        if (!bankRequested && short.none { it.filled }) {
            bot.log("Initial banking skipped. Banking request hook returned false.")
            return true
        }
        if (kit != null && short.isNotEmpty() && !bot.inventory.isFull &&
            !kit.worthTrip(bot, short, setOfNotNull(zones.firstOrNull()?.entryItem))) {
            bot.log("Not going to the bank first: it holds no ${short.joinToString { it.what }}.")
            script.onBankCantHelp(short.first())
            return false
        }
        val deposited = if (kit?.supplies.orEmpty().none { it.kept }) handler.banking.travelToBankDepositAll()
            else handler.banking.travelToBankOpen() && deposit()
        if (!deposited) {
            bot.log("Initial banking failed. Could not travel to bank and deposit inventory.")
            return false
        }

        bot.log("Initial bank deposit complete. Running initial banking hook.")
        if (!script.awaitSafe(ActionSafety.NON_COMBAT)) return false
        if (!topUp(true, zones, null)) return false
        bot.log("Initial banking hook complete.")
        return true
    }

    /**
     * One pass of the trip asked for while the bot works in [zone]: whether it is still worth making, then the walk to
     * the bank and the visit, in order. A trip that isn't made on this pass stays asked for when it can be made later.
     */
    suspend fun pass(zone: SubZone): Pass {
        val decision = decide(script::kit, setOfNotNull(zone.entryItem))
        if (decision == Decision.Drop) clear()
        if (!bot.inventory.isFull && !active) return Pass.NoTrip

        val wildernessTrip = bot.inWilderness()
        if (!active && wildernessTrip &&
            handler.banking.noteWildernessItems(script.wildernessNotingItems()) { script.going && !active }) {
            return if (ready()) Pass.Noted else Pass.NotMade
        }
        if (!script.isSafe() || !script.going) return Pass.NotMade
        if (decision is Decision.CantHelp) {
            bot.log("Not going to the bank: it holds no ${decision.supplies.joinToString { it.what }}, and the bot carries " +
                        "nothing to put away.")
            clear()
            val supply = decision.supplies.first()
            if (supply.whenNone is Supply.WhenNone.Retreat) {
                val why = "out of ${supply.what}, and the bank holds none"
                if (retreat(why)) bot.log("Retreating to the bank: $why. activeZone=$zone")
            } else script.onBankCantHelp(supply)
            return Pass.NotMade
        }
        if (!script.onBankRequested(false)) {
            bot.log(
                "Banking request aborted by hook. inventoryFull=${bot.inventory.isFull}, " +
                        "forceBanking=$active, activeZone=$zone"
            )
            return Pass.NotMade
        }

        bot.log(
            "Banking required. reason=${label ?: "inventoryFull"}, " +
                    "activeZone=$zone"
        )
        if (futile()) {
            bot.log("Ending the script: the last $futileTrips bank trips came with no work in between. " +
                        "activeZone=$zone")
            script.stop()
            return Pass.NotMade
        }

        if (!active) startFromFullInventory()
        if (!script.awaitSafe()) return Pass.NotMade
        when (walk.reach(zone, script.bankParent(zone), wildernessTrip)) {
            BankWalk.Reached.Open -> {}
            BankWalk.Reached.Interrupted -> return Pass.NotMade
            BankWalk.Reached.Retry -> {
                ask()
                return Pass.NotMade
            }
            BankWalk.Reached.Stranded -> {
                failed(zone)
                return Pass.NotMade
            }
            BankWalk.Reached.NoBank -> {
                ask()
                failed(zone)
                return Pass.NotMade
            }
        }

        if (!ready()) return Pass.NotMade
        depositBegun()
        if (script.depositsInventory && !deposit(setOfNotNull(zone.entryItem))) {
            bot.log("Auto-inventory deposit failed. Will retry banking next cycle. activeZone=$zone")
            ask()
            failed(zone)
            return Pass.NotMade
        }
        if (!ready()) return Pass.NotMade
        bot.log("Running banking hook. initial=false")
        if (!topUp(false, listOf(zone), zone)) return Pass.NotMade
        bot.log("Banking hook complete. Returning to active zone. activeZone=$zone")
        if (!ready()) return Pass.NotMade
        clear()
        failedAttempts = 0
        leftBank = Mark(bot)
        return Pass.Made
    }

    /**
     * Whether a trip that a pause cut short, for work in [zone], is still worth carrying on: the bot may have got what
     * it went for, or have nothing left to put away. A trip that isn't is called off.
     */
    fun resumes(zone: SubZone): Boolean {
        val kit = script.kit()
        val keep = setOfNotNull(zone.entryItem)
        if (decide({ kit }, keep) == Decision.Drop) {
            bot.log("Dropping the bank trip the pause interrupted: the bot has what it went for. activeZone=$zone")
            clear()
            return false
        }
        if (nothingLeftOnResume(kit, keep)) {
            bot.log("Dropping the bank trip the pause interrupted: there is nothing left to put away. activeZone=$zone")
            clear()
            return false
        }
        return true
    }

    // The steps at the bank.

    /**
     * Forgets the supplies the bot no longer runs short of, as after a pause in which it got some, then says whether
     * the trip is still worth making. A trip whose deposit has begun is always finished.
     *
     * @param kit What the bot carries, or `null` for a script that declares no kit. Only asked for when the bank has to
     * be checked, since most passes have no trip to decide.
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     */
    private fun decide(kit: () -> TripKit?, keep: Set<Int>): Decision {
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
     * before. The kit is asked again after depositing, since fills that follow the free space have grown.
     *
     * @return `true` if nothing is left to deposit.
     */
    private suspend fun deposit(keep: Set<Int> = emptySet()): Boolean {
        val kept = script.kit()?.supplies.orEmpty().filter { it.kept }
        if (!handler.banking.depositInventory(keep + kept.flatMap { it.ids })) return false
        for (supply in script.kit()?.supplies.orEmpty().filter { it.kept }) {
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
     * After the deposit: runs the script's step before the top-up, then the jungle cure, the kit's top-up and the
     * script's own bank hook.
     *
     * @param jungle Where the bot is about to work, for the jungle cure.
     * @param zone The zone the bot works in, for the log, or `null` before it has one.
     * @return `false` if the visit ends before the bank hook.
     */
    private suspend fun topUp(initial: Boolean, jungle: Collection<SubZone>, zone: SubZone?): Boolean {
        if (!script.beforeKitTopUp(initial)) return true
        BotJungleCure.pack(bot, jungle)
        if (!fetchKit(zone)) return false
        if (!initial && !ready()) return false
        script.onBankOpen(initial)
        return true
    }

    /**
     * Tops up the kit at an open bank ([fetch]).
     *
     * @return `false` if the bot can't go on with this trip, after running [Script.onBankCantHelp] for a supply the bank
     * has none of.
     */
    private suspend fun fetchKit(zone: SubZone?): Boolean {
        val kit = script.kit() ?: return true
        val fetched = fetch(kit, safe = { script.awaitSafe(ActionSafety.NON_COMBAT) }, allowed = { script.going })
        return when (fetched) {
            Fetched.Done -> true
            Fetched.Interrupted -> false
            Fetched.BankFailed -> {
                failed(zone)
                false
            }
            is Fetched.CantHelp -> {
                clear()
                script.onBankCantHelp(fetched.supply)
                false
            }
        }
    }

    /**
     * Tops up the kit's managed supplies ([Supply.filled]) at an open bank. A supply the trip was made for counts as
     * required for it.
     *
     * @param safe Waits until the bot may use the bank, or says it can't.
     * @param allowed Whether the script may still go on.
     */
    private suspend fun fetch(kit: TripKit, safe: suspend () -> Boolean, allowed: () -> Boolean): Fetched {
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
    private fun nothingLeftOnResume(kit: TripKit?, keep: Set<Int>): Boolean =
        kit != null && kit.coversRestock && reason !is Reason.Retreat && fromFullInventory && !restockPending &&
            supplies.isEmpty() && !bot.inventory.isFull && !kit.carriesDeposit(bot, keep) &&
            kit.supplies.none { it.isShort(bot) && (it.required || it.banked(bot) > 0) }

    /**
     * Whether the bot may use the bank now. Combat scripts may walk away from an attacker, but bank clicks and hooks
     * need peace; until then the trip stays asked for, to be finished on a later pass.
     */
    private fun ready(): Boolean {
        if (script.isSafe(ActionSafety.NON_COMBAT)) return true
        ask()
        return false
    }

    // The counts.

    /**
     * What the bot had as it left the bank last time, to tell whether it worked before it needed the bank again.
     */
    private var leftBank: Mark? = null

    /**
     * Bank trips in a row that the bot made without having worked since the trip before.
     */
    private var futileTrips = 0

    /**
     * Bank attempts in a row that failed outright, since the last one that finished.
     */
    private var failedAttempts = 0

    /**
     * Counts a bank attempt that failed outright: no bank to use, a click that didn't reach it, a bank that never opened
     * or a deposit that didn't go through. A bot that can't bank after [MAX_FAILED_BANK_ATTEMPTS] tries in a row ends
     * the script.
     *
     * @param zone The zone the bot works in, for the log.
     */
    private fun failed(zone: SubZone?) {
        if (++failedAttempts < MAX_FAILED_BANK_ATTEMPTS) return
        bot.log("Ending the script: the last $failedAttempts bank attempts failed. activeZone=$zone")
        script.stop()
    }

    /**
     * Counts a new bank trip as futile when the bot did no work since it left the bank last time. Whatever sends a bot
     * back to the bank without its supplies, or back before it can use them, ends here instead of looping.
     *
     * @return `true` once [MAX_FUTILE_BANK_TRIPS] futile trips came in a row.
     */
    private fun futile(): Boolean {
        val mark = leftBank ?: return false
        leftBank = null
        futileTrips = if (mark.workedSince(bot)) 0 else futileTrips + 1
        return futileTrips >= MAX_FUTILE_BANK_TRIPS
    }

    /**
     * What a bot has as it leaves the bank. It worked since if it gained experience, or gained items other than by
     * eating: a bite of cake leaves a smaller cake, so food counts as one total.
     */
    private class Mark(bot: Bot) {

        private val experience = experience(bot)
        private val items = items(bot)
        private val food = food(bot)

        fun workedSince(bot: Bot): Boolean = experience(bot) != experience || food(bot) > food ||
                items(bot).any { (id, amount) -> amount > (items[id] ?: 0L) }

        private fun experience(bot: Bot): Double = bot.skills.sumOf { it.experience }

        private fun items(bot: Bot): Map<Int, Long> = bot.inventory.filterNotNull()
            .filter { it.id !in Food.ID_TO_FOOD }
            .groupingBy { it.id }
            .fold(0L) { total, item -> total + item.amount }

        private fun food(bot: Bot): Int = bot.inventory.count { it != null && it.id in Food.ID_TO_FOOD }
    }
}
