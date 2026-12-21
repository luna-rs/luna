package api.bot.script

import api.bot.action.BotJungleCure
import api.bot.action.BotActionHandler.Companion.WEB_WALK_AREA_RADIUS
import api.bot.action.food.BotFood
import api.bot.bank.BankChoice
import api.bot.bank.BankTrip
import api.bot.bank.TripKit
import api.bot.bank.Supply
import api.bot.Suspendable.naturalDelay
import api.bot.Suspendable.naturalMicroDelay
import api.bot.webwalk.plan.BankAccess
import api.bot.action.trading.BotMarketplace
import api.bot.zone.SubZone
import api.bot.zone.ProductionZones
import api.bot.zone.ZoneArrival
import io.luna.game.model.Position
import api.predef.*
import com.google.gson.JsonObject
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotEquipmentPreferences
import io.luna.game.model.item.Equipment.AMMUNITION
import io.luna.game.model.item.Equipment.SHIELD
import io.luna.game.model.item.Equipment.WEAPON
import io.luna.game.action.ActionType
import io.luna.game.model.Entity
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import io.luna.util.GsonUtils
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Provides the shared lifecycle for bot scripts that operate inside one selected [SubZone] at a time.
 *
 * A zoned script is built around a reusable loop:
 * - validate subclass setup
 * - optionally perform initial banking
 * - select a reachable candidate zone
 * - run subclass activity while the bot is close enough to that zone
 * - bank when required
 * - recover if the bot wanders too far away
 * - complete once the configured duration expires
 *
 * This class is intended for skilling, harvesting, thieving, combat training, resource collecting, and other bot
 * activities where the same behaviour can run in multiple candidate zones.
 *
 * Subclasses own the actual activity through [executeInZone]. They may also customize setup, banking, and pause
 * cleanup through [onInit], [onBankRequested], [onBankOpen], and [onPaused].
 *
 * @param bot The bot running this script.
 * @param duration The remaining amount of time this script should run before completing normally.
 * @param zones The mutable candidate-zone list used by this script while selecting and rotating active zones.
 * @author lare96
 */
abstract class ZonedBotScript(bot: Bot, var duration: Duration, val zones: MutableList<SubZone>) :
    BotScript(bot) {

    /**
     * A portable-production tile chosen after arrival and rejoined after banking or displacement.
     */
    private var workPosition: Pair<SubZone, Position>? = null

    /**
     * Creates a zoned script from persisted script data.
     *
     * @param bot The bot running this script.
     * @param data The saved zoned script data to restore from.
     */
    constructor(bot: Bot, data: ZonedBotScriptData) : this(bot, data.duration, data.zones)

    companion object {

        /**
         * How many arrival tiles a bot tries to reach before it walks to the zone's [SubZone.arrival] instead.
         */
        const val ARRIVAL_TRIES = 3

        /**
         * How near where a paused script stopped something must happen to belong to its zone. Farther away, the bot
         * was on other work run on top of it, such as a PK trip.
         */
        const val PAUSED_WORK_RADIUS = 32

        /**
         * Serializable state shared by all [ZonedBotScript] implementations.
         *
         * This stores the generic state needed to resume a zoned script: the remaining duration and the candidate zones
         * that may still be selected. Subclasses may extend this type when they need to persist script-specific state.
         */
        open class ZonedBotScriptData : BotScriptData() {

            /**
             * The remaining amount of time this script should continue running for.
             */
            var duration: Duration = Duration.ZERO

            /**
             * The candidate zones this script can operate in.
             */
            var zones: MutableList<SubZone> = ArrayList(0)

            override fun load(data: JsonObject) {
                duration = data.get("duration").asLong.milliseconds
                zones = GsonUtils.getAsType(data.get("zones"), Array<String>::class.java)
                    .mapNotNull {
                        // Preserve saved sessions from before the lower temple's level was corrected.
                        SubZone.fromSavedName(if (it == "LVL_20_WILDERNESS_CHAOS_TEMPLE")
                            "LVL_12_WILDERNESS_CHAOS_TEMPLE" else it)
                    }
                    .toMutableList()
            }

            override fun save(data: JsonObject) {
                val zoneNames = zones.map { it.name }
                data.addProperty("duration", duration.inWholeMilliseconds)
                data.add("zones", GsonUtils.toJsonTree(zoneNames))
            }
        }
    }

    /**
     * The last wall-clock timestamp used to subtract elapsed runtime from [duration].
     */
    private var timestamp = 0L

    /**
     * Whether this script can still extend its duration to reach the bot's aim.
     */
    private var mayRunOn = true

    /**
     * Whether this activity allows extra time for a nearly completed bot goal.
     */
    protected open val allowsGoalExtension = true

    /** A paused initializer must finish its gear and banking work before a resumed session can run. */
    private var initialPreparationComplete = false

    /**
     * The bot's deaths when it last began its gear and banking work. A death takes everything the bot wears and carries,
     * so a session resumed after one does that work again.
     */
    private var preparedAtDeaths = 0L

    /**
     * Whether the bot has died since it last got ready ([init]), so the death took what it wore and carried. The resumed
     * script gets ready again after its [onInit].
     */
    protected val diedSinceReady: Boolean
        get() = initialPreparationComplete && bot.memory.self.deaths() != preparedAtDeaths

    /**
     * The bank object currently cached for the selected active zone.
     *
     * A bank that [BankChoice] chose is only kept for one trip: the bot chooses again on the next, which is usually the
     * same booth unless someone is at it. A bank that a subclass sets is kept. It is cleared when the active zone changes,
     * when the cached bank can no longer be interacted with, or when the script is paused.
     */
    protected var cachedBank: Entity?
        get() = trip.walk.cachedBank
        set(value) {
            trip.walk.cachedBank = value
        }

    /**
     * This script's bank trips (see [BankTrip]): the one under way, why it is made, and how it runs. The trip asks the
     * script for its kit and its bank hooks.
     */
    private val trip = BankTrip(bot, object : BankTrip.Script {
        override fun kit() = kitWithCure()
        override suspend fun onBankRequested(initial: Boolean) = this@ZonedBotScript.onBankRequested(initial)
        override suspend fun beforeKitTopUp(initial: Boolean) = this@ZonedBotScript.beforeKitTopUp(initial)
        override suspend fun onBankOpen(initial: Boolean) = this@ZonedBotScript.onBankOpen(initial)
        override suspend fun onBankCantHelp(supply: Supply) = this@ZonedBotScript.onBankCantHelp(supply)
        override fun bankParent(zone: SubZone) = this@ZonedBotScript.bankParent(zone)
        override fun wildernessNotingItems() = this@ZonedBotScript.wildernessNotingItems()
        override val depositsInventory get() = depositInventoryWhenBanking
        override fun isSafe(safety: ActionSafety?) = if (safety == null) isActionSafe() else isActionSafe(safety)
        override suspend fun awaitSafe(safety: ActionSafety?) =
            if (safety == null) awaitActionSafety() else awaitActionSafety(safety)
        override val going get() = !isPaused() && !isTerminated()
        override fun stop() {
            this@ZonedBotScript.stop()
        }
    })

    /**
     * Whether a bank trip is under way. Scripts ask for one with [bankFor], [retreatToBank], [bankToUnload] or
     * [bankToPrepare], and call it off with [cancelBankTrip].
     */
    protected val forceBanking: Boolean get() = trip.active

    /**
     * Asks for a bank trip because the bot ran out of [supplies], or with none given, of what its [tripKit] says is short.
     * The trip is only made if the bank holds enough of one of them for a use or the bot carries something to put away.
     * Otherwise the supply's [Supply.whenNone] runs instead ([onBankCantHelp]), and the bot never walks to the bank to
     * find out, but for [Supply.WhenNone.Retreat], which walks out all the same. With none at all, as for a full
     * inventory, the trip is made as it always was.
     */
    protected fun bankFor(vararg supplies: Supply) {
        val kit = tripKit()
        trip.askFor(if (supplies.isEmpty()) kit?.short(bot).orEmpty() else supplies.map { kit?.own(it) ?: it })
    }

    /**
     * Sends the bot to the bank because it must leave: staying is unsafe, or the trip is over. Unlike [bankFor] the trip
     * is always made, whatever the bank holds, since the walk out is the point. It is logged as a retreat so that it
     * isn't taken for a supply trip that came back empty.
     *
     * @param reason Why the bot leaves, for the log.
     */
    protected fun retreatToBank(reason: String) {
        if (trip.retreat(reason)) bot.log("Retreating to the bank: $reason. activeZone=$activeZone")
    }

    /**
     * Sends the bot to the bank to make room or to put away what it gathered, as when the inventory is full or the
     * bot has collected all it wanted. Unlike [bankFor] the trip is always made, as it was before the kit.
     */
    protected fun bankToUnload() {
        trip.forSpace()
    }

    /**
     * Sends the bot to the bank to get ready in the script's own bank hook ([onBankOpen]): to change gear, restock what
     * the kit doesn't cover, or set up again after buying. A trip it starts is always made. One already asked for keeps
     * its reason, so a trip for supplies ([bankFor]) can still be skipped when the bank holds none of them.
     *
     * @param reason Why the bot goes, for the log.
     */
    protected fun bankToPrepare(reason: String) {
        if (!trip.active) bot.log("Going to the bank to prepare: $reason. activeZone=$activeZone")
        trip.ask()
    }

    /**
     * Calls off the bank trip under way, as when the script got what it went for some other way.
     */
    protected fun cancelBankTrip() {
        trip.clear()
    }

    /**
     * Counts a step that [onBankRequested] can't get past, for a reason that lasts, as a failed bank attempt: too many
     * in a row end the script ([BankTrip.MAX_FAILED_BANK_ATTEMPTS]), where a refusal alone only puts the trip off.
     */
    protected fun bankAttemptFailed() {
        trip.failed(activeZone)
    }

    /**
     * Whether the bank trip under way is a retreat ([retreatToBank]), which a bank hook shouldn't hold back.
     */
    protected val retreating: Boolean get() = trip.reason is BankTrip.Reason.Retreat

    /**
     * What the bot carries for this work (see [TripKit]): the one list that says what a bank trip is for. Each trip
     * tops up its [Supply.filled] supplies after depositing and [beforeKitTopUp], and before [onBankOpen], and a
     * required one the bank can't give runs [onBankCantHelp]. Asked whenever it is needed, so amounts can follow the
     * free space. `null`, the default, leaves the script's supplies to [onBankOpen] and makes every trip as before. For
     * work in the jungle a trip carries the bot's cure at its head as well ([kitWithCure]).
     */
    protected open fun tripKit(): TripKit? = null

    /**
     * The [tripKit] with the jungle cure ([BotJungleCure.supply]) at its head, for work in [activeZone] or, before one
     * is chosen, in any of the candidate [zones]. First, so the work's own supplies can't fill its place. A kit that
     * already lists an antipoison carries that instead. A script without a kit gets one of the cure alone, which
     * doesn't cover a trip's restock.
     */
    private fun kitWithCure(): TripKit? {
        val kit = tripKit()
        val cure = BotJungleCure.supply(bot, activeZone?.let { listOf(it) } ?: zones) { stop() } ?: return kit
        if (kit == null) return TripKit(listOf(cure), coversRestock = false)
        if (kit.supplies.any { supply -> supply.ids.any { it in cure.ids } }) return kit
        return TripKit(listOf(cure) + kit.supplies, kit.coversRestock)
    }

    /**
     * Forces the script to deposit the entire inventory whenever a banking trip is performed.
     *
     * Subclasses can set this when the bot should mindlessly deposit its entire inventory.
     */
    protected var depositInventoryWhenBanking = true

    /**
     * What this script works at that runs out and that other players can take first, or `null` when no one else can
     * use it up, as with fishing spots, ranges and anvils. Only scripts with a resource remember a zone as crowded and
     * skip it for that.
     */
    protected open val resource: BotPlacesMemory.Resource? = null

    /**
     * The subzone currently selected as this script's working area.
     *
     * The bot keeps this zone until the script completes, the zone becomes unreachable, or [executeInZone] rejects
     * it. The script may keep an active zone while the bot is walking back toward it, but subclass execution is
     * only called once the bot is close enough to the zone.
     */
    protected var activeZone: SubZone? = null
        private set(value) {
            if (value != field) creditWork()
            field = value
        }

    /**
     * The zone this script works in, for code that only observes it. `null` while it is paused, travelling to its first
     * zone or choosing one.
     */
    val workingZone: SubZone? get() = activeZone

    /**
     * When the bot started its current stretch of work in [activeZone], or `0` while it isn't working there.
     */
    private var workingSince = 0L

    /**
     * The candidate zone the bot is travelling to before it becomes [activeZone].
     */
    private var travelZone: SubZone? = null

    /**
     * The zone the bot was working in or travelling to when this script was last paused. A combat child that teleports
     * the bot home to escape an attacker records it in [Bot.lastEscape], so the bot keeps away from it for a while.
     */
    var interruptedZone: SubZone? = null
        private set

    /**
     * Where the bot was when this script was last paused.
     */
    private var interruptedAt: Position? = null

    /**
     * The zone whose bank trip the last pause interrupted. The trip carries on for it when the script resumes, or for the
     * zone the bot chooses next when it no longer works in this one ([resumeBankTrip]), or, when the resumed script
     * can't go on, the bot finishes the walk to that zone's bank before the script ends.
     */
    private var interruptedBankTrip: SubZone? = null

    /**
     * The zone whose bank the bot walks out to while a resumed script ends ([endAtBank]), so that a pause on that walk
     * records the trip again.
     */
    private var walkingOut: SubZone? = null

    /**
     * The original candidate-zone list used for one retry pass after travel-based selection failures.
     *
     * Runtime selection may remove zones from [zones]. This snapshot lets the script make one rebuilt retry pass
     * before deciding that no zone can be reached.
     */
    val originalZones = zones.toList()

    final override suspend fun init(resumed: Boolean): Boolean {
        bot.log("Initializing. resumed=$resumed, duration=$duration, candidateZones=${zones.size}")

        if (originalZones.isEmpty()) {
            bot.log("Initialization failed. No candidate zones were configured.")
            return true
        }

        if (!awaitActionSafety()) return true
        if (!avoidRememberedPlaces()) {
            bot.log("Every candidate zone is one the bot stays away from after dying there. Choosing another activity.")
            return endAtBank(resumed)
        }
        if (!BotJungleCure.avoidWithoutCure(bot, zones)) {
            bot.log("Every candidate zone is in Karamja, and the bot owns no cure for the jungle's poison. Choosing another activity.")
            return endAtBank(resumed)
        }
        if (duration <= Duration.ZERO) return endAtBank(resumed)
        if (!onInit(resumed)) {
            bot.log("Initialization hook returned false. Stopping script.")
            return endAtBank(resumed)
        }

        if (!awaitActionSafety()) return true
        if (!avoidRecentEscape()) {
            bot.log("Every candidate zone is near a recent escape. Stopping script so another activity is chosen.")
            return true
        }
        timestamp = System.currentTimeMillis()

        val deaths = bot.memory.self.deaths()
        if (!resumed || !initialPreparationComplete || deaths != preparedAtDeaths) {
            if (resumed && initialPreparationComplete) bot.log("Died since getting ready. Getting ready again.")
            initialPreparationComplete = false
            preparedAtDeaths = deaths
            bot.log("Initial setup complete. Equipping required gear. candidateZones=${zones.size}")
            val equipmentLocator = equipment()
            if (!awaitActionSafety()) return true
            if (equipmentLocator != null &&
                !equipmentLocator.locateAndEquip(trip.carried(zones)) { !isPaused() && !isTerminated() }) {
                if (!awaitActionSafety()) return true
                bot.log("Gear required for this script could not be equipped.")
                onEquipmentFailed(equipmentLocator)
                bot.naturalDelay()
            }
            if (!awaitActionSafety()) return true
            if (!trip.first(zones)) return true

            orderByRememberedPlaces()
            initialPreparationComplete = true
        }

        bot.log("Initialization complete.")
        return false
    }

    final override suspend fun run(): Boolean {
        val passTick = world.currentTick
        if (!isActionSafe()) {
            bot.naturalMicroDelay()
            return false
        }
        if (bot.runEnergy >= 50 && !bot.walking.isRunning) {
            bot.walking.isRunning = true
            bot.log("Enabled running. runEnergy=${bot.runEnergy}")
        }

        if (!checkDuration()) {
            val leaving = beforeLeavingZone()
            if (leaving) creditWork()
            return leaving
        }

        if (beforeZoneWork()) {
            bot.naturalMicroDelay()
            return false
        }

        if (forceBanking && activeZone == null) resumeBankTrip()

        // A failed banking attempt keeps forceBanking set. Retry it from here instead of travelling
        // back to the work zone without the supplies that sent us to the bank.
        if (forceBanking && activeZone != null) {
            bankIfNeeded()
            bot.naturalMicroDelay()
            return false
        }


        // A trip still under way has no zone here, so it is made at the bank of the zone chosen next, before the walk.
        if (!ensureActiveZone(travel = !forceBanking)) {
            bot.log("No active zone could be selected. Stopping script. remainingCandidates=${zones.size}")
            return true
        }

        if (!awaitActionSafety()) return true
        val zone = activeZone
        if (!forceBanking && zone != null && zone.isWithinDistance(bot, 64)) {
            val marketplace = BotMarketplace.forZone(zone)
            if ((marketplace != null && !marketplace.contains(bot.position) || zone in ProductionZones.PORTABLE) &&
                (bot.isLocked || bot.actions.size(ActionType.STRONG) > 0 || bot.actions.size(ActionType.WEAK) > 0)) {
                bot.naturalMicroDelay()
                return false
            }
            val prepared = if (zone in ProductionZones.PORTABLE) preparePortableWorkArea(zone)
                else prepareMarketplace(marketplace)
            if (!isActionSafe()) return !awaitActionSafety()
            if (prepared && workingSince == 0L) workingSince = System.currentTimeMillis()
            if (prepared) trip.backAtWork()
            val accepted = prepared && executeInZone()
            if (!isActionSafe()) return !awaitActionSafety()
            if (!accepted) {
                if (!beforeLeavingZone()) return false
                val removed = zones.remove(zone)
                bot.log(
                    "Execution rejected active zone. zone=$zone, removed=$removed, " +
                            "remainingCandidates=${zones.size}"
                )
                cachedBank = null
                activeZone = null

                if (zones.isEmpty()) {
                    bot.log("No candidate zones remain after execution rejection. Stopping script.")
                    return true
                }
            }
        }

        if (!awaitActionSafety()) return true
        bankIfNeeded()
        // Pause only after a pass that finished within one tick; one that walked, clicked or waited already paused.
        if (world.currentTick == passTick) bot.naturalMicroDelay()
        return false
    }

    final override fun paused() {
        remainingDuration()
        timestamp = 0L
        if (this is InventoryBotScript) pausePlannedProduction()
        bot.log("Pausing script. Clearing cached bank and active zone.")

        interruptedZone = activeZone ?: travelZone ?: walkingOut
        interruptedAt = bot.position
        interruptedBankTrip = if (forceBanking) interruptedZone else null
        cachedBank = null
        activeZone = null
        travelZone = null
        workPosition = null
        onPaused()
    }

    /**
     * A pause clears the active zone. If it came during a bank trip that is still worth making ([BankTrip.resumes]), the
     * trip carries on to that zone's bank instead of walking back to the zone first. When the bot has since escaped from
     * the zone or can no longer enter it, the trip is made for the zone it chooses next, at that zone's bank, before it
     * walks there: a bot that was leaving hurt or full doesn't walk into new work first.
     */
    private fun resumeBankTrip() {
        val zone = interruptedBankTrip ?: return
        interruptedBankTrip = null
        if (!trip.resumes(zone)) return
        if (zone !in zones || zone.entryBlocker(bot) != null) {
            bot.log("Making the bank trip the pause interrupted for the next zone: the bot no longer works in $zone.")
            return
        }
        activeZone = zone
        bot.log("Resuming the bank trip the pause interrupted. activeZone=$zone")
    }

    /**
     * Ends a resumed script that can't go on for its own reasons. If a pause cut a bank trip short and the bot is still
     * near that trip's zone, it first finishes the walk to the bank ([BankTrip.walkOut]), so that it doesn't end where
     * it stopped, such as in the camp a combat bot was retreating from. A bot that has since gone far, by dying, a
     * teleport or an escape, ends where it is.
     *
     * @return `true`, so that [init] ends the script.
     */
    private suspend fun endAtBank(resumed: Boolean): Boolean {
        val zone = interruptedBankTrip
        if (resumed && zone != null && forceBanking && zone.isWithinDistance(bot, 64) && trip.resumes(zone)) {
            walkingOut = zone
            try {
                trip.walkOut(zone)
            } finally {
                walkingOut = null
            }
            if (!forceBanking) interruptedBankTrip = null
        }
        return true
    }

    /**
     * The zone that something at [position] happened in for this script: the zone it works in or travels to, or while
     * paused, the zone it stopped at if [position] is inside it or within [PAUSED_WORK_RADIUS] tiles of where it stopped.
     */
    fun zoneOf(position: Position): SubZone? = activeZone ?: travelZone ?: interruptedZone?.takeIf {
        it.area.contains(position) || interruptedAt?.isWithinDistance(position, PAUSED_WORK_RADIUS) == true
    }

    /**
     * Records a death at [position] against the work destination in the bot's memory, including deaths on the way
     * there. Two deaths close together keep the bot away from that destination across its activities, and three for
     * days of play. Idle queued work, and work paused far from where the bot died, is not charged.
     *
     * @return Whether the bot now stays away from the destination.
     */
    fun recordActivityDeath(position: Position): Boolean {
        val zone = zoneOf(position) ?: return false
        if (!bot.rememberPlace(zone, BotPlacesMemory.Event.DIED)) return false
        bot.log("Repeated deaths travelling to or working in $zone. Staying away from it.")
        return true
    }

    /**
     * Drops the candidate zones the bot remembers badly before setup: those it stays away from after dying there, and
     * those where it recently found this script's [resource] taken while another candidate remains.
     *
     * @return `false` if that leaves no candidate zones.
     */
    private fun avoidRememberedPlaces(): Boolean {
        zones.removeAll { bot.findsDangerous(it) }
        if (zones.any { !bot.findsPacked(it, resource) }) zones.removeAll { bot.findsPacked(it, resource) }
        return zones.isNotEmpty()
    }

    /**
     * Orders the candidate zones at random, favouring places the bot knows well over ones that were dangerous or where
     * this script's [resource] was crowded.
     */
    private fun orderByRememberedPlaces() {
        val ordered = bot.byRememberedPlaces(zones, resource, ::placeQuality) { it }
        zones.clear()
        zones.addAll(ordered)
    }

    /** Relative productivity of a work destination, when the activity can estimate it. */
    protected open fun placeQuality(zone: SubZone): Double = 1.0

    /**
     * Credits the time since [workingSince] to the familiarity of [activeZone].
     */
    private fun creditWork() {
        val zone = activeZone
        val since = workingSince
        workingSince = 0L
        if (zone != null && since > 0L) bot.memory.places.worked(zone.name, System.currentTimeMillis() - since)
    }

    /**
     * Drops the candidate zones the bot was recently chased out of, so that resuming or starting this script doesn't
     * walk the bot straight back to the attacker it ran from. Like a zone rejected by
     * [executeInZone], a dropped zone isn't selected again by this script.
     *
     * @return `false` if that leaves no candidate zones.
     */
    private fun avoidRecentEscape(): Boolean {
        val escape = bot.recentEscape ?: return true
        val avoided = zones.filter { escape.avoids(it) }
        if (avoided.isEmpty()) return true
        zones.removeAll(avoided)
        bot.log("Avoiding zones near a recent escape. escape=$escape, avoided=$avoided, " +
                "remainingCandidates=${zones.size}")
        return zones.isNotEmpty()
    }

    /**
     * Runs one cycle of subclass-specific behaviour inside the selected active zone.
     *
     * Implementations should perform the actual activity for the script, such as chopping a tree, mining a rock,
     * fighting an NPC, stealing from a stall, collecting resources, or selecting a target inside the zone.
     *
     * This method is only called when the bot is close enough to the active zone and banking is not currently forced.
     * Return `false` when the zone should be removed from the current candidate list and another zone should be
     * selected on a later cycle.
     *
     * @return `true` if {@code zone} is still usable, or `false` to reject it.
     */
    abstract suspend fun executeInZone(): Boolean

    /**
     * Services an activity-owned interlude before banking or returning to a work zone. Returning true consumes this
     * cycle while retaining normal safety, duration and pause handling. Ordinary zoned activities bypass this hook.
     */
    protected open suspend fun beforeZoneWork(): Boolean = false

    /**
     * Reaches a work zone after selection, banking or displacement. Activities with native alternative entrances
     * override this rather than duplicating the zone lifecycle or bypassing their entrance on later bank trips.
     */
    protected open suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess = BankAccess.ALL): Boolean {
        if (bank == BankAccess.COINS && zone in bot.subZones && bot.position.z == zone.arrival.z) {
            if (bot.bank.isOpen) bot.overlays.closeWindows()
            return true
        }
        if (zone.arrivalSpread > 0) {
            val focus = arrivalFocus(zone) ?: zone.arrival
            if (!isActionSafe()) return false
            val tried = HashSet<Position>()
            for (attempt in 0 until ARRIVAL_TRIES) {
                val tile = ZoneArrival.pick(bot, zone, focus, tried) ?: break
                tried += tile
                if (handler.webWalkTo(tile, bank = bank, fallback = false)) return true
                if (!isActionSafe()) return false
                bot.log("Couldn't reach the arrival tile $tile in $zone. Drawing another.")
            }
        }
        return handler.webWalkTo(zone.arrival, WEB_WALK_AREA_RADIUS, bank = bank)
    }

    /**
     * What the bot works at in [zone], such as a target or an object, for a zone whose arrival tile is drawn near the
     * work ([SubZone.arrivalSpread]). Asked on every arrival, so a different target can be chosen each time.
     *
     * @return Where it is, or `null` to arrive near [SubZone.arrival].
     */
    protected open suspend fun arrivalFocus(zone: SubZone): Position? = null

    /**
     * Obtains the entry item through the ordinary supply flow before travelling to the zone.
     */
    private suspend fun travelToZone(zone: SubZone, bank: BankAccess = BankAccess.ALL): Boolean {
        val item = zone.entryItem
        if (item != null && zone !in bot.subZones && !handler.shop.obtainWantedItem(item)) {
            bot.log("Could not get the item the zone's entrance needs. zone=$zone, item=${itemName(item)}")
            return false
        }
        return travelToWorkZone(zone, bank)
    }

    /**
     * Selects the banking parent when an activity uses an alternative entrance whose bank differs from its work zone.
     */
    protected open fun bankParent(zone: SubZone) = zone.bankZone(bot)

    /**
     * Rejoins a precise marketplace work tile after initial travel, banking or displacement.
     * A failed or unavailable work area is rejected through the normal zoned retry lifecycle.
     * Ordinary resource/facility destinations bypass this check. Existing webwalking owns navigation.
     */
    protected open suspend fun prepareMarketplace(marketplace: BotMarketplace?): Boolean {
        if (marketplace == null || marketplace.contains(bot.position) && marketplace.canWorkAt(bot, bot.position)) return true
        val tile = marketplace.availableWorkPositions(bot).randomOrNull() ?: return false
        return handler.webWalkTo(tile) && bot.position == tile && marketplace.contains(bot.position)
    }

    /**
     * Chooses visible, free bank-work tiles after arriving. Live collision and footprints are checked
     * again after navigation; failure rejects this destination through the existing zoned lifecycle.
     */
    private suspend fun preparePortableWorkArea(zone: SubZone): Boolean {
        val current = workPosition
        if (current?.first == zone && bot.position == current.second &&
            ProductionZones.canWorkAt(bot, zone, current.second)) return true
        if (bot.isLocked || bot.actions.size(ActionType.STRONG) > 0 || bot.actions.size(ActionType.WEAK) > 0) return true
        if (!bot.position.isViewable(zone.inside) && !handler.webWalkTo(zone.inside)) return false
        if (!isActionSafe() || bot.actions.size(ActionType.WEAK) > 0) return true
        val tile = ProductionZones.availableWorkPositions(bot, zone).randomOrNull() ?: return false
        workPosition = zone to tile
        return handler.webWalkTo(tile) && bot.position == tile && ProductionZones.canWorkAt(bot, zone, tile)
    }

    /**
     * Builds the equipment request used by this script.
     *
     * This method describes what gear the bot should try to wear during script execution. Implementations should
     * return a [BotGearLocator] that represents the desired equipment.
     *
     * @return A locator that can find and equip the gear required by this script, `null` to leave equipment as-is.
     */
    open suspend fun equipment(): BotGearLocator? {
        val purpose = if (randBoolean() || bot.personality.isSocial) setOf(BotGearPurpose.SHOW_OFF)
        else setOf(BotGearPurpose.SKILLING)
        val selected = BotGearSelector.find(bot, purpose)
        if (!bot.preferences.isSkiller &&
            BotEquipmentPreferences.fillsEquipmentGaps(bot.username.orEmpty(), bot.personality.intelligence)) {
            selected.fillAll(setOf(BotEquipmentPreferences.planningPurpose(bot))) {
                it.index == WEAPON || it.index == AMMUNITION ||
                    it.index == SHIELD && selected.equipment[WEAPON] == null
            }
        }
        return selected.buildLocator()
    }

    /**
     * Runs subclass-specific initialization before the normal script loop begins.
     *
     * Subclasses can use this to validate configuration, choose tools, prepare temporary state, reject invalid goals, or
     * perform setup that must happen before the initial banking trip.
     *
     * @param resumed Whether this script is being resumed from a previous paused or saved state.
     *
     * @return `true` if initialization succeeded, otherwise `false`.
     */
    open suspend fun onInit(resumed: Boolean): Boolean {
        return true
    }

    /**
     * Runs immediately before this script attempts a banking cycle.
     *
     * This hook is called after the script determines that banking is required, but before it resolves or travels to a
     * bank. Subclasses can override this to stop actions, clear targets, cancel combat or skilling state, prepare local
     * flags, or block banking while another state must finish first.
     *
     * @param initial `true` when called during script initialization, or `false` during normal banking.
     *
     * @return `false` to abort the banking request for this cycle, or `true` to start trying to bank.
     */
    open suspend fun onBankRequested(initial: Boolean): Boolean {
        return true
    }

    /**
     * Activity outputs that may be noted while keeping the current tools and supplies usable.
     */
    protected open fun wildernessNotingItems(): Set<Int> = emptySet()

    /**
     * Runs at the open bank after the deposit and before the [tripKit] is topped up, for what changes the bank or the
     * kit first: buying supplies, choosing gear, or ending the session at the bank. The kit takes its supplies after
     * this, so a step that leaves the bank, and deposits again when it comes back, loses none of them. A step that
     * leaves the bank opens it again before it returns ([reopenBank]).
     *
     * @param initial `true` when called during script initialization, or `false` during normal banking.
     * @return `false` to skip the rest of this visit: the kit top-up and [onBankOpen].
     */
    open suspend fun beforeKitTopUp(initial: Boolean): Boolean = true

    /**
     * Opens the trip's bank again for a [beforeKitTopUp] step that left it, and puts the inventory away as the trip
     * did, keeping what the trip keeps ([BankTrip.reopen]).
     *
     * @return Whether the bank is open with the inventory put away.
     */
    protected suspend fun reopenBank(): Boolean = trip.reopen()

    /**
     * Runs after the bot has opened a bank and deposited its inventory during a banking cycle, after [beforeKitTopUp]
     * and the [tripKit] top-up.
     *
     * Subclasses can override this to withdraw tools, food, runes, ammo, potions, teleport items, or any other supplies
     * required before returning to the active zone.
     *
     * This hook is suspendable by design. The base class assumes that once this method returns, the subclass has either
     * prepared enough state to continue or has intentionally chosen to let a later script cycle request banking again.
     *
     * @param initial `true` when called during script initialization, or `false` during normal banking.
     */
    open suspend fun onBankOpen(initial: Boolean) {

    }

    /**
     * Runs instead of a bank trip asked for with [bankFor] when the bank doesn't hold what it was for and the bot has
     * nothing to put away, and at the bank when it has none of a required [Supply] of the [tripKit]. The default does
     * the supply's [Supply.whenNone]: it ends the script, for food the brain gets food next the way the bot's kind
     * does, then resumes the interrupted script (see [BotFood.ranOut]), and for [Supply.WhenNone.Want] the bot wants
     * the item, as it does for [Supply.WhenNone.Retreat] with an amount. A trip called off where the bot works for a
     * [Supply.WhenNone.Retreat] supply becomes a retreat instead, and doesn't run this. The trip is already called off
     * when this runs, so an override that carries on doesn't retry it.
     *
     * @param supply What the trip was for.
     */
    protected open suspend fun onBankCantHelp(supply: Supply) {
        when (val none = supply.whenNone) {
            is Supply.WhenNone.Do -> {
                none.block()
                return
            }
            Supply.WhenNone.GetFood -> if (remainingDuration() > Duration.ZERO) BotFood.ranOut(this)
            is Supply.WhenNone.Want -> supply.want(bot, none.amount)
            is Supply.WhenNone.Retreat -> none.want?.let { supply.want(bot, it) }
            Supply.WhenNone.Stop -> {}
        }
        stop()
    }

    /**
     * Runs when this script is paused.
     *
     * Subclasses can override this to clear temporary state, release selected targets, reset local counters, or discard
     * cached activity-specific data.
     */
    open fun onPaused() {

    }

    open suspend fun onNewActiveZone(lastZone: SubZone?) {

    }

    /**
     * Releases activity-owned world resources before completion or abandoning a working area.
     * False retains the current area so interrupted cleanup can retry without rotating camps.
     */
    protected open suspend fun beforeLeavingZone(): Boolean = true

    open suspend fun onEquipmentFailed(equipmentLocator: BotGearLocator) {

    }

    /**
     * Charges elapsed work before handing the remaining budget to a continuation. Uninitialized scripts have not
     * started their clock yet; their configured budget is retained until normal initialization.
     */
    protected fun remainingDuration(): Duration {
        if (timestamp == 0L) return duration
        val now = System.currentTimeMillis()
        duration -= (now - timestamp).milliseconds
        timestamp = now
        return duration
    }

    /**
     * Updates [duration] using the elapsed time since the previous duration check.
     *
     * @return `true` if this script still has time remaining, otherwise `false`.
     */
    private fun checkDuration(): Boolean {
        val previous = duration
        remainingDuration()

        if (duration <= Duration.ZERO) {
            val more = if (mayRunOn && allowsGoalExtension) BotGoals.runOn(bot) else null
            if (more != null) {
                mayRunOn = false
                duration = more
                bot.log("Duration expired close to the bot's aim. Running on for $more.")
                return true
            }
            bot.log("Duration expired. Completing script normally. elapsed=${previous - duration}")
            return false
        }

        return true
    }

    /**
     * Ends this script within [within] at the latest, as when the bot has just reached what it was working toward.
     * The usual end of the script still follows, so it leaves its zone and banks as it would.
     */
    fun windDown(within: Duration) {
        mayRunOn = false
        if (remainingDuration() > within) {
            duration = within
            bot.log("Winding down within $within.")
        }
    }

    /**
     * The default takes the first of the remembered-place order, or for a dextrous bot the nearest zone, a known one
     * counting as nearer. Resource scripts may retain a preferred mine.
     */
    protected open fun selectWorkZone(): SubZone? =
        if (bot.personality.isDextrous) zones.minByOrNull {
            bot.position.computeLongestDistance(it.inside) / bot.memory.places.preference(it.name, resource)
        }
        else zones.firstOrNull()

    /**
     * Returns the candidates that can be reconsidered after failed travel.
     */
    protected open fun retryCandidates(): List<SubZone> = originalZones

    /**
     * Ensures this script has an active zone selected and starts travel toward it when needed.
     *
     * If an active zone already exists, this method succeeds immediately when the bot is close enough or already walking
     * back toward it. Otherwise, it attempts to return to that zone and clears it if travel fails.
     *
     * If no active zone exists, this method selects a candidate from [zones]. Dextrous bots prefer the closest
     * candidate, while other bots use the current shuffled list order. Failed travel candidates are removed from the
     * runtime candidate list. If all candidates fail once, the original candidate list is restored for one final retry
     * pass before the script gives up.
     *
     * An interrupted travel result defers selection without rejecting its candidate. A later cycle retries it.
     *
     * @param travel Whether the bot travels to the zone it selects. Without it the zone is only selected, so that the
     * bank trip under way is made at that zone's bank first ([bankIfNeeded]), and the walk back after the trip takes
     * the bot there.
     * @return `true` if selection can continue, or `false` if no zone can be selected or the bot became inactive.
     */
    private suspend fun ensureActiveZone(travel: Boolean = true): Boolean {
        activeZone?.let { zone ->
            if (zone.isWithinDistance(bot, 64) || !bot.walking.isEmpty) {
                return true
            }

            bot.log("Bot wandered too far from active zone. Returning. activeZone=$zone")
            val returned = travelToZone(zone)
            if (!isActionSafe()) return awaitActionSafety()
            if (returned) {
                bot.log("Return travel started for active zone. activeZone=$zone")
                return true
            }

            if (!beforeLeavingZone()) return true
            bot.log("Could not return to active zone. Clearing it. activeZone=$zone")
            cachedBank = null
            activeZone = null
        }

        bot.log("Selecting active zone. remainingCandidates=${zones.size}, dextrous=${bot.personality.isDextrous}")

        var rebuilt = false
        while (activeZone == null) {
            val newZone = selectWorkZone()

            if (newZone == null) {
                bot.log("Failed to select active zone because no candidate zones remain.")
                return false
            }

            if (bot.findsDangerous(newZone)) {
                zones.remove(newZone)
                continue
            }
            val blocker = newZone.entryBlocker(bot)
            if (blocker != null) {
                zones.remove(newZone)
                bot.log("Skipping candidate zone the bot can't enter. zone=$newZone, reason=$blocker")
                continue
            }

            bot.log("Trying candidate zone. zone=$newZone, remainingCandidates=${zones.size}")

            if (newZone in bot.subZones) {
                val lastZone = activeZone
                activeZone = newZone
                onNewActiveZone(lastZone)
                cachedBank = null
                bot.log("Selected active zone because bot is already inside it. zone=$newZone")
                return true
            }

            if (!travel) {
                val lastZone = activeZone
                activeZone = newZone
                onNewActiveZone(lastZone)
                cachedBank = null
                bot.log("Selected active zone. The bank trip under way comes before the travel there. zone=$newZone")
                return true
            }

            travelZone = newZone
            val arrived = travelToZone(newZone)
            travelZone = null
            if (!isActionSafe()) return awaitActionSafety()
            if (arrived) {
                val lastZone = activeZone
                activeZone = newZone
                onNewActiveZone(lastZone)
                cachedBank = null
                bot.log("Selected active zone after successful travel request. zone=$newZone")
                return true
            }

            zones.remove(newZone)
            bot.log("Failed to travel to candidate zone. zone=$newZone, remainingCandidates=${zones.size}")

            if (zones.isEmpty()) {
                if (rebuilt) {
                    bot.log("All candidate zones failed after rebuilt retry pass. Stopping script.")
                    return false
                }

                val escape = bot.recentEscape
                zones.addAll(retryCandidates().filterNot {
                    escape?.avoids(it) == true || bot.findsDangerous(it) || it.entryBlocker(bot) != null
                })
                if (zones.size > 1) {
                    orderByRememberedPlaces()
                }

                bot.log("Rebuilt candidate zone list for final retry pass. candidateZones=${zones.size}")
                rebuilt = true
            }
        }

        bot.log("Could not generate active zone. Trying again next script cycle.")
        return false
    }

    /**
     * Makes the bank trip under way, one pass at a time ([BankTrip.pass]), and walks the bot back to its zone: after a
     * trip, after noting its load in the Wilderness, or when it strayed with no trip to make.
     */
    private suspend fun bankIfNeeded() {
        if (!awaitActionSafety()) return
        val activeZone = activeZone ?: return
        when (trip.pass(activeZone)) {
            BankTrip.Pass.NoTrip -> if (!activeZone.isWithinDistance(bot, 64) && bot.walking.isEmpty) {
                bot.log("Bot is outside active zone after activity cycle. Returning. activeZone=$activeZone")
                travelToZone(activeZone, BankAccess.COINS)
            }
            BankTrip.Pass.Noted -> travelToZone(activeZone, BankAccess.NONE)
            BankTrip.Pass.Made -> {
                creditWork()
                // Marketplace and portable work tiles are rejoined before the next activity by their own handlers.
                if (BotMarketplace.forZone(activeZone) == null && activeZone !in ProductionZones.PORTABLE)
                    travelToZone(activeZone, BankAccess.COINS)
            }
            BankTrip.Pass.NotMade -> {}
        }
    }
}
