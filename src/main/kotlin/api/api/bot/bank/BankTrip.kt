package api.bot.bank

import api.bot.Suspendable.naturalMicroDelay
import api.bot.action.BotActionHandler
import api.bot.script.BotScript.ActionSafety
import api.bot.zone.SubZone
import api.bot.zone.Zone
import engine.controllers.Controllers.inWilderness
import engine.controllers.WildernessLocatableController
import game.player.item.consume.food.Food
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot

/**
 * The bank trips of a bot's [api.bot.script.ZonedBotScript]: why a trip is made, whether it is still worth making, and
 * the trip itself, run in order. Getting to the bank is [BankWalk]'s, and what goes in and out of the inventory there
 * is [BankInventory]'s.
 *
 * How bot banking fits together. This package answers three questions:
 *
 * **What does the bot carry?**
 * - [Supply] is one thing it carries: how much it works with, how much a trip tops it up to and what to do when the
 *   bank has none. [Supplies] names the usual ones.
 * - [TripKit] is a script's list of them.
 * - [BankFood] is the food it takes from its bank: which food counts, how much of it the bot carries and banks, and
 *   the withdrawal. A kit's food ([Supply.Food]) and the scripts that bank by hand both take food through it.
 * - [BankFetch] is what a script without a kit carries: one visit to the bank for an order, a rule per item.
 *
 * **Why does it go, and what does it do there?**
 * - [BankTrip], this class, in four parts:
 *   - The trip under way. The script asks for one with a [Reason]: supplies it ran short of ([Reason.Restock]), a
 *     retreat that is made whatever the bank holds ([Reason.Retreat]), room for what it gathered ([Reason.Space]), or
 *     a plain trip. A full inventory starts one by itself ([Reason.FullInventory]).
 *   - Running it. [pass] makes a trip asked for while the bot works: it says whether the trip is still worth making,
 *     has [BankWalk] reach a bank, has [BankInventory] put away all but the kit, runs the script's step before the
 *     top-up (where it may buy or change gear), has [BankInventory] top the kit up and runs the script's own bank hook.
 *     [first] makes the first trip of a session, before the bot has chosen a zone, at the nearest bank, with the same
 *     steps at the bank. [resumes] says whether a trip a pause cut short is still worth carrying on, and [walkOut]
 *     finishes its walk to the bank when the resumed script can't go on. The script answers through [Script]: its
 *     kit and its bank hooks.
 *   - The steps at the bank: [decide], and [topUp] with the script's hooks around the kit's top-up.
 *   - The counts: attempts that failed and trips made with no work in between, which end the script after too many
 *     in a row. Work counts from when the bot is back at work after a trip ([backAtWork]).
 * - [BankInventory] is the bot's inventory at the open bank: it puts away all but the kit and tops the kit up. An
 *   order ([BankFetch]) puts away with the same steps, and takes each item out as a [Supply], as a kit does.
 *
 * **Which bank, and how does it get there?**
 * - [BankChoice] chooses the bank and the booth, within a [BankScope], swayed by the bot's [BankTaste], among the
 *   [BankBuildings].
 * - [BankWalk] takes the bot to an open bank for the zone it works in: the bank it remembers, one it chooses, and the
 *   fallbacks when neither can be reached.
 *
 * **Which of these does a script use?**
 * - A script that works in a zone and banks again and again declares a [TripKit]. [BankTrip] makes the trips, and the
 *   script never clicks a bank for its supplies.
 * - A script that goes to the bank once for something gives [BankFetch] an order: a quest's items, a minigame's
 *   supplies, room for what it is about to pick up. Amounts are what the bot carries when it leaves, so what it
 *   carries already counts, and nothing is put away unless the order says so.
 * - A script clicks the bank itself ([api.bot.action.BotBankingActionHandler]) only at a bank that is already open for
 *   it: in a trip's hooks ([Script.beforeKitTopUp], [Script.onBankOpen]), in the block of a [BankFetch.visit], and in
 *   the helpers those call.
 * - Still opening a bank on their own: the shop rounds that come back to the bank between shops, the gear, potion,
 *   bank space and PK loadout helpers under [api.bot.action], and farming.
 *
 * Outside this package:
 * - A script says what it carries in its own `tripKit`. A long list has its own file beside the script, as combat's
 *   does in [game.bot.scripts.BotCombatKit].
 * - [api.bot.script.ZonedBotScript] says when the bot banks and what its hooks do, puts the jungle cure
 *   ([api.bot.action.BotJungleCure.supply]) at the head of the kit for work in the jungle, and walks back to its zone
 *   after a trip.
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

        /**
         * How many times a walk out, or a walk back to the bank during a visit ([reopen]), waits for peace at the bank
         * and tries it again before it gives up.
         */
        const val MAX_WALK_OUT_RETRIES = 3

        /**
         * How many walk outs in a row that got nowhere give up the trip. A walk out got nowhere when the next one
         * begins within [STALLED_WALK_OUT_TILES] of where it began.
         */
        const val MAX_STALLED_WALK_OUTS = 3

        /**
         * How near the start of the walk out before it the next one must begin for that one to have got nowhere.
         */
        const val STALLED_WALK_OUT_TILES = 2
    }

    /**
     * What a trip asks of the script it is made for. [api.bot.script.ZonedBotScript] answers with its kit and its bank
     * hooks of the same names.
     */
    interface Script {

        /**
         * What the bot carries for its work, the jungle cure included, or `null` when that is nothing.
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
         * For supplies the bot ran short of. Only made while the bank holds enough of one of them for a use or the bot
         * has something to put away.
         *
         * @property supplies What the trip is meant to get, until it is made or skipped.
         */
        class Restock(val supplies: MutableSet<Supply>) : Reason

        /**
         * The bot must leave: staying is unsafe, the work is over, or a supply ran out with none in the bank. Always
         * made.
         *
         * @property why Why the bot leaves, for the log.
         * @property supply The supply that ran out, whose fallback runs at the bank, or `null`.
         */
        class Retreat(val why: String, val supply: Supply? = null) : Reason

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
         * The bank holds too few of each of [supplies] for a use and the bot has nothing to put away, so the trip would
         * get it nothing.
         */
        class CantHelp(val supplies: List<Supply>) : Decision
    }

    // The trip under way.

    /**
     * Fare estimates retained until the trip completes, including across interrupted walks and deposits.
     */
    private var setOffCoins: Int? = null
    private var returnFareCoins: Int? = null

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
     * Turns the trip into a retreat. A retreat for no supply keeps the supply of the retreat already under way, so
     * that supply's fallback still runs at the bank ([walkOut]).
     *
     * @param supply The supply that ran out, if that is why.
     * @return Whether it wasn't one already.
     */
    fun retreat(why: String, supply: Supply? = null): Boolean {
        val earlier = reason as? Reason.Retreat
        reason = Reason.Retreat(why, supply ?: earlier?.supply)
        return earlier == null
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
        setOffCoins = null
        returnFareCoins = null
        walkOutFrom = null
        stalledWalkOuts = 0
    }


    // Running the trip.

    /**
     * How the bot gets to an open bank, and the bank it remembers.
     */
    val walk = BankWalk(bot, allowed = { script.isSafe() }, safe = { script.awaitSafe() })

    private val handler: BotActionHandler = bot.actionHandler

    /**
     * What the bot puts away and takes out at the bank.
     */
    private val inventory = BankInventory(bot, handler)

    /**
     * What the bot carries for its work before it has chosen a zone: the supplies its kit keeps at the bank and the
     * entry items of the candidate zones, as [first] keeps them, and its coins, unless one of the zones is in the
     * Wilderness, where a bot takes none along. The script's gear step, which comes before the first trip, leaves these
     * in the inventory instead of putting them away for the trip to take out again, and makes no bank visit of its own
     * for a bot that already wears its gear and carries nothing else
     * ([engine.bot.gear.BotGearLocator.locateAndEquip]).
     *
     * @param zones The candidate zones.
     */
    fun carried(zones: List<SubZone>): Set<Int> {
        val kept = script.kit()?.supplies.orEmpty().filter { it.kept }.flatMapTo(HashSet()) { it.ids }
        zones.mapNotNullTo(kept) { it.entryItem }
        if (zones.none { WildernessLocatableController.levelAt(it.inside) > 0 }) kept += TripKit.COINS
        return kept
    }

    /**
     * The coins a trip for work in [zone] leaves the bank with ([deposit]): twice what the walk to the bank cost
     * it in fares and tolls, for the walk back to work and the next walk to the bank. None when the walk cost nothing,
     * and none for work in the Wilderness, where a bot takes none along.
     *
     * @param setOff The coins the bot carried as it set off for the bank.
     */
    private fun fareCoins(zone: SubZone, setOff: Int): Int {
        val fares = setOff - bot.inventory.computeAmountForId(TripKit.COINS)
        return if (fares <= 0 || WildernessLocatableController.levelAt(zone.inside) > 0) 0
            else minOf(2L * fares, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Puts away all but what a trip for work in [zone] keeps: the kit's kept supplies, the zone's entry item and its
     * [coins] for the fares ([fareCoins]), the coins the bot is short of taken from the bank before the top-up. A bot
     * that can't carry all of them keeps none: the walker takes coins out only for a bot that carries too few for the
     * way out, and then the fares and the dearest of them again ([api.bot.webwalk.plan.TripNeeds]), so fewer might pay
     * the fare out but not the fare home. A script that keeps its inventory at the bank puts nothing away.
     */
    private suspend fun deposit(zone: SubZone, coins: Int): Boolean {
        if (!script.depositsInventory) return true
        val keep = setOfNotNull(zone.entryItem)
        val kitKeepsCoins = script.kit()?.supplies.orEmpty().any { it.kept && TripKit.COINS in it.ids }
        if (TripKit.COINS in keep || kitKeepsCoins) return inventory.deposit(script::kit, keep)
        val short = coins - bot.inventory.computeAmountForId(TripKit.COINS)
        val fares = if (short <= 0 || bot.bank.computeAmountForId(TripKit.COINS) >= short) coins else 0
        if (!inventory.deposit(script::kit, keep, fares)) return false
        val remaining = fares - bot.inventory.computeAmountForId(TripKit.COINS)
        if (remaining <= 0 || inventory.takeCoins(remaining) { script.going }) return true
        // The take didn't go through, which leaves too few for the fare home. A pause redoes the deposit on resuming.
        return !script.going || TripKit.COINS !in bot.inventory || inventory.putAwayAll(TripKit.COINS)
    }

    /**
     * Takes the bot back to the bank of a later trip for [zone] and opens it, after a step at the bank left it
     * ([reopen]). A bank that isn't at peace yet, or that moved, is waited for and tried again, up to
     * [MAX_WALK_OUT_RETRIES] times.
     *
     * @return Whether the bank is open.
     */
    private suspend fun backToBank(zone: SubZone): Boolean {
        repeat(MAX_WALK_OUT_RETRIES + 1) {
            when (walk.reach(zone, script.bankParent(zone), bot.inWilderness(), again = true)) {
                BankWalk.Reached.Open -> return true
                BankWalk.Reached.Retry -> if (!script.awaitSafe(ActionSafety.NON_COMBAT) || !script.going) return false
                else -> return false
            }
        }
        return false
    }

    /**
     * Opens the nearest bank for the first trip and puts away all but what it keeps: the kit's kept supplies and the
     * entry items of the candidate zones ([keep]). A bot that carries none of these puts everything away.
     */
    private suspend fun openFirst(kit: TripKit?, keep: Set<Int>): Boolean {
        val keeps = kit?.supplies.orEmpty().any { it.kept } || keep.any { it in bot.inventory }
        return if (!keeps) handler.banking.travelToBankDepositAll()
            else handler.banking.travelToBankOpen() && inventory.deposit(script::kit, keep)
    }

    /**
     * The first trip of a session, before the bot has chosen a zone to work in. It is made when the script asks for one
     * or a required supply that the kit tops up is short, and only if the bank can help, at the nearest bank. It keeps
     * the kit and the entry items of the candidate zones, as a later trip keeps the active zone's. An attempt that fails
     * outright is made again, and [MAX_FAILED_BANK_ATTEMPTS] in a row end the script, as for a later trip. A first trip
     * that is made ends as a later trip ends: the trip asked for is done, and the counts start from it.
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
        val keep = zones.mapNotNullTo(HashSet()) { it.entryItem }
        if (kit != null && short.isNotEmpty() && !bot.inventory.isFull && !kit.worthTrip(bot, short, keep)) {
            bot.log("Not going to the bank first: it holds no ${short.joinToString { it.what }}.")
            script.onBankCantHelp(short.first())
            return false
        }
        while (true) {
            if (!openFirst(kit, keep)) {
                bot.log("Initial banking failed. Could not travel to bank and deposit inventory.")
                if (!script.going) return false
                failed(null)
                if (!tryAgain()) return false
                continue
            }

            bot.log("Initial bank deposit complete. Running initial banking hook.")
            if (!script.awaitSafe(ActionSafety.NON_COMBAT)) return false
            when (topUp(true, null) { openFirst(kit, keep) }) {
                Visit.DONE -> break
                Visit.FAILED -> if (!tryAgain()) return false
                Visit.ENDED -> return false
            }
        }
        bot.log("Initial banking hook complete.")
        made()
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
                if (retreat(why, supply)) bot.log("Retreating to the bank: $why. activeZone=$zone")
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
        val exhausted = futile() || futileTrips >= MAX_FUTILE_BANK_TRIPS
        if (exhausted && reason !is Reason.Retreat) {
            bot.log("Ending the script: the last $futileTrips bank trips came with no work in between. " +
                        "activeZone=$zone")
            script.stop()
            return Pass.NotMade
        }

        if (!active) startFromFullInventory()
        if (!script.awaitSafe()) return Pass.NotMade
        if (setOffCoins == null) setOffCoins = bot.inventory.computeAmountForId(TripKit.COINS)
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
        if (exhausted) {
            bot.log("Ending the script at the bank after $futileTrips trips with no work in between.")
            script.stop()
            return Pass.NotMade
        }
        depositBegun()
        val coins = if (WildernessLocatableController.levelAt(zone.inside) > 0) 0
            else returnFareCoins ?: fareCoins(zone, setOffCoins ?: 0)
        returnFareCoins = coins
        if (!deposit(zone, coins)) {
            bot.log("Auto-inventory deposit failed. Will retry banking next cycle. activeZone=$zone")
            ask()
            failed(zone)
            return Pass.NotMade
        }
        if (!ready()) return Pass.NotMade
        bot.log("Running banking hook. initial=false")
        if (topUp(false, zone) { backToBank(zone) && deposit(zone, coins) } != Visit.DONE) return Pass.NotMade
        bot.log("Banking hook complete. Returning to active zone. activeZone=$zone")
        if (!ready()) return Pass.NotMade
        made()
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

    /**
     * Finishes the walk to the bank of a trip that a pause cut short, for a script that can't go on once it resumed, so
     * the bot ends at the bank instead of where it stopped. At the bank a retreat for a supply runs that supply's
     * fallback ([Script.onBankCantHelp]) when the bank still can't help, as an uninterrupted retreat ends there. A bank
     * that isn't at peace yet, or that moved, is waited for and tried again, up to [MAX_WALK_OUT_RETRIES] times. A walk
     * that fails ends the trip where the bot stands; one that a pause cuts short, or a pause during the wait, leaves the
     * trip as it was, for the next resume. After [MAX_STALLED_WALK_OUTS] walk outs in a row that got nowhere, the bot
     * gives up and ends where it stands.
     *
     * @param zone The zone whose bank the trip was for.
     */
    suspend fun walkOut(zone: SubZone) {
        if (stalled()) {
            bot.log("Giving up the bank trip: the last $stalledWalkOuts walks to the bank were cut short where they " +
                "began. The script ends where the bot stands. activeZone=$zone")
            clear()
            return
        }
        bot.log("Finishing the bank trip the pause interrupted before the script ends. activeZone=$zone")
        if (!script.awaitSafe()) return
        var retries = 0
        while (true) {
            when (walk.reach(zone, script.bankParent(zone), bot.inWilderness())) {
                BankWalk.Reached.Open -> {
                    val supply = (reason as? Reason.Retreat)?.supply
                    clear()
                    if (supply != null && !supply.bankCovers(bot)) {
                        bot.log("The bank has no ${supply.what} for this trip.")
                        script.onBankCantHelp(supply)
                    }
                    return
                }
                BankWalk.Reached.Interrupted -> return
                BankWalk.Reached.Retry -> {
                    if (retries++ < MAX_WALK_OUT_RETRIES) {
                        if (!script.awaitSafe(ActionSafety.NON_COMBAT) || !script.going) return
                        continue
                    }
                    bot.log("Couldn't use the bank: it was never at peace. The script ends where the bot stands. " +
                        "activeZone=$zone")
                    clear()
                    return
                }
                BankWalk.Reached.Stranded, BankWalk.Reached.NoBank -> {
                    bot.log("Couldn't reach the bank. The script ends where the bot stands. activeZone=$zone")
                    clear()
                    return
                }
            }
        }
    }

    /**
     * Waits before a first trip's next attempt, as the passes of a later trip wait between attempts.
     *
     * @return `false` if the script can't go on, or the last attempts failed too often ([failed]).
     */
    private suspend fun tryAgain(): Boolean {
        if (!script.going || failedAttempts >= MAX_FAILED_BANK_ATTEMPTS) return false
        bot.naturalMicroDelay()
        return script.awaitSafe()
    }

    // The steps at the bank.

    /**
     * How a visit to the open bank went ([topUp]).
     */
    private enum class Visit {

        /**
         * The visit is over: the script's step ended it, or the bank hook ran.
         */
        DONE,

        /**
         * The bank holds a supply that the bot couldn't withdraw, counted as a failed attempt.
         */
        FAILED,

        /**
         * The visit stops short: the script was paused or stopped, the bot must wait for peace, or the bank can't help.
         */
        ENDED
    }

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
     * How the visit under way opens its bank again and puts the inventory away ([reopen]), while the script's step
     * before the top-up runs.
     */
    private var reopening: (suspend () -> Boolean)? = null

    /**
     * Opens the bank of the visit under way again, for a step before the top-up ([Script.beforeKitTopUp]) that left it
     * to buy supplies, and puts the inventory away as the visit did: all but the kit's kept supplies, the entry items
     * and the coins for the fares. A later trip goes back to its own bank ([BankWalk.reach]), and the first trip to the
     * nearest. Outside such a step it opens the nearest bank and puts everything away.
     *
     * @return Whether the bank is open with the inventory put away.
     */
    suspend fun reopen(): Boolean = reopening?.invoke() ?: handler.banking.travelToBankDepositAll()

    /**
     * After the deposit: runs the script's step before the top-up, then the kit's top-up and the script's own bank
     * hook.
     *
     * @param zone The zone the bot works in, for the log, or `null` before it has one.
     * @param reopen Opens the bank again and puts the inventory away as the visit did, for the step before the top-up.
     */
    private suspend fun topUp(initial: Boolean, zone: SubZone?, reopen: suspend () -> Boolean): Visit {
        reopening = reopen
        val stepped = try {
            script.beforeKitTopUp(initial)
        } finally {
            reopening = null
        }
        if (!stepped) return if (script.going) Visit.DONE else Visit.ENDED
        val fetched = fetchKit(zone)
        if (fetched != Visit.DONE) return fetched
        // The first trip has no later pass to come back on, so it waits for peace where a later trip waits for a pass.
        if (if (initial) !script.awaitSafe(ActionSafety.NON_COMBAT) else !ready()) return Visit.ENDED
        script.onBankOpen(initial)
        return if (script.going) Visit.DONE else Visit.ENDED
    }

    /**
     * Tops up the kit at an open bank ([BankInventory.fetch]). For a supply the bank has none of, it runs
     * [Script.onBankCantHelp].
     */
    private suspend fun fetchKit(zone: SubZone?): Visit {
        val kit = script.kit() ?: return Visit.DONE
        val fetched = inventory.fetch(kit, supplies, safe = { script.awaitSafe(ActionSafety.NON_COMBAT) },
            allowed = { script.going })
        return when (fetched) {
            BankInventory.Fetched.Done -> Visit.DONE
            BankInventory.Fetched.Interrupted -> Visit.ENDED
            BankInventory.Fetched.BankFailed -> {
                failed(zone)
                Visit.FAILED
            }
            is BankInventory.Fetched.CantHelp -> {
                clear()
                script.onBankCantHelp(fetched.supply)
                Visit.ENDED
            }
        }
    }

    /**
     * Whether an interrupted full-inventory trip has nothing left to do, so a resumed script can skip it. Only a trip
     * that hasn't started depositing, with a kit that covers the whole restock, can tell: supplies the script withdraws
     * itself, and legacy hooks, may restock supplies that this class has no way to check.
     */
    private fun nothingLeftOnResume(kit: TripKit?, keep: Set<Int>): Boolean =
        kit != null && kit.coversRestock && reason !is Reason.Retreat && fromFullInventory && !restockPending &&
            supplies.isEmpty() && !bot.inventory.isFull && !kit.carriesDeposit(bot, keep) &&
            kit.supplies.none { it.isShort(bot) && (it.required || it.bankCovers(bot)) }

    /**
     * Whether the bot may use the bank now. Combat scripts may walk away from an attacker, but bank clicks and hooks
     * need peace; until then the trip stays asked for, to be finished on a later pass.
     */
    private fun ready(): Boolean {
        if (script.isSafe(ActionSafety.NON_COMBAT)) return true
        ask()
        return false
    }

    /**
     * Ends a trip the bot made: it is no longer asked for, the failed attempts start again, and what the bot leaves
     * with is marked so the next trip can tell whether it worked in between. The mark is taken again when the bot is
     * back at work ([backAtWork]).
     */
    private fun made() {
        clear()
        failedAttempts = 0
        leftBank = Mark(bot)
        walkingBack = true
    }

    // The counts.

    /**
     * Where the last walk out of the trip under way began.
     */
    private var walkOutFrom: Position? = null

    /**
     * Walk outs of the trip under way in a row that got nowhere: each one cut short within [STALLED_WALK_OUT_TILES]
     * of where it began.
     */
    private var stalledWalkOuts = 0

    /**
     * Counts the walk out about to begin against the one before. A pause that cuts every walk out short at once, such
     * as a reflex that keeps firing, gets the bot nowhere; a fight that pauses a bot again and again on its way out
     * still takes it nearer the bank each time, so only walk outs that got nowhere count.
     *
     * @return `true` once [MAX_STALLED_WALK_OUTS] in a row got nowhere.
     */
    private fun stalled(): Boolean {
        val here = bot.position
        val from = walkOutFrom
        val nowhere = from != null && here.isWithinDistance(from, STALLED_WALK_OUT_TILES)
        stalledWalkOuts = if (nowhere) stalledWalkOuts + 1 else 0
        walkOutFrom = here
        return stalledWalkOuts >= MAX_STALLED_WALK_OUTS
    }

    /**
     * What the bot had as it left the bank last time, or as it got back to work after that ([backAtWork]), to tell
     * whether it worked before it needed the bank again.
     */
    private var leftBank: Mark? = null

    /**
     * Whether the bot has left the bank of its last trip and isn't back at work yet.
     */
    private var walkingBack = false

    /**
     * Bank trips in a row that the bot made without having worked since the trip before.
     */
    private var futileTrips = 0

    /**
     * Bank attempts in a row that failed outright, since the last one that finished.
     */
    private var failedAttempts = 0

    /**
     * Counts a bank attempt that failed outright: no bank to use, a click that didn't reach it, a bank that never opened,
     * a deposit that didn't go through, or a step the script can't get past before the trip
     * ([api.bot.script.ZonedBotScript.bankAttemptFailed]). A bot that can't bank after [MAX_FAILED_BANK_ATTEMPTS] tries
     * in a row ends the script.
     *
     * @param zone The zone the bot works in, for the log.
     */
    fun failed(zone: SubZone?) {
        if (++failedAttempts < MAX_FAILED_BANK_ATTEMPTS) return
        bot.log("Ending the script: the last $failedAttempts bank attempts failed. activeZone=$zone")
        script.stop()
    }

    /**
     * Marks again what the bot has once it is back at work after a trip, so that what it gained on the walk back
     * doesn't count as work: experience from a shortcut or a fight on the road, or coins the walker took out for a
     * fare. A bot that needs the bank again before it gets back to work is still judged by what it had as it left the
     * bank.
     */
    fun backAtWork() {
        if (!walkingBack) return
        walkingBack = false
        if (leftBank != null) leftBank = Mark(bot)
    }

    /**
     * Counts a new bank trip as futile when the bot did no work since it got back to work after its last trip, or since
     * it left the bank if it never got back. Whatever sends a bot back to the bank without its supplies, or back before
     * it can use them, ends here instead of looping.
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
     * What a bot has as it leaves the bank, or as it gets back to work. It worked since if it gained experience, or
     * gained items other than by eating: a bite of cake leaves a smaller cake, so food counts as one total.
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
