package api.bot.script

import api.bot.action.BotJungleCure
import api.bot.action.BotActionHandler.Companion.WEB_WALK_AREA_RADIUS
import api.bot.action.food.BotFood
import api.bot.bank.BankChoice
import api.bot.bank.BankScope
import api.bot.action.SUPPLY_TRIP_TIMEOUT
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
import engine.controllers.Controllers.inWilderness
import io.luna.game.model.item.Equipment.AMMUNITION
import io.luna.game.model.item.Equipment.WEAPON
import io.luna.game.model.item.Item
import game.player.item.consume.food.Food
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
         * How many bank trips in a row, each with no work done since the one before, end a script.
         */
        const val MAX_FUTILE_BANK_TRIPS = 3

        /**
         * How near where a paused script stopped something must happen to belong to its zone. Farther away, the bot
         * was on other work run on top of it, such as a PK trip.
         */
        const val PAUSED_WORK_RADIUS = 32

        /**
         * How many bank attempts in a row that fail outright end a script.
         */
        const val MAX_FAILED_BANK_ATTEMPTS = 5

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
     * The bank object currently cached for the selected active zone.
     *
     * A bank that [BankChoice] chose is only kept for one trip: the bot chooses again on the next, which is usually the
     * same booth unless someone is at it. A bank that a subclass sets is kept. It is cleared when the active zone changes,
     * when the cached bank can no longer be interacted with, or when the script is paused.
     */
    protected var cachedBank: Entity? = null

    /**
     * The cached bank selected for the last trip by this script.
     */
    private var chosenBank: Entity? = null

    /**
     * Forces the next script cycle to perform a banking trip.
     *
     * Subclasses can set this when the bot should bank before its inventory is full, such as when supplies are low,
     * required tools are missing, loot should be deposited early, or the current activity cannot continue. Clearing it
     * also forgets what the trip was for ([bankFor]).
     */
    protected var forceBanking = false
        set(value) {
            field = value
            if (!value) {
                tripNeeds.clear()
                tripForFullInventory = false
                bankRestockPending = false
                retreat = null
                spaceTrip = false
            }
        }

    /**
     * Why the bank trip under way is a retreat ([retreatToBank]), or `null` when it isn't one.
     */
    private var retreat: String? = null

    /**
     * Whether the bank trip under way is for room in the inventory or to put loot away ([bankForSpace]).
     */
    private var spaceTrip = false

    /**
     * What the bank trip that [bankFor] asked for is meant to get, until that trip is made or skipped.
     */
    private val tripNeeds = LinkedHashSet<TripNeed>()

    /**
     * Whether the bank trip under way was started by a full inventory, so that a resumed one is only made if there
     * is still something to put away.
     */
    private var tripForFullInventory = false

    /**
     * A bank visit has begun processing the inventory. A pause may happen after depositing some or all of it, before
     * the script's withdrawal hook runs.
     */
    private var bankRestockPending = false

    /**
     * Asks for a bank trip because the bot ran out of [needs], or with none given, of what its [tripKit] says is short.
     * The trip is only made if the bank holds some of one of them or the bot carries something to put away. Otherwise the
     * need's fallback runs instead ([onBankCantHelp]), and the bot never walks to the bank to find out. With no needs at
     * all, as for a full inventory, the trip is made as it always was.
     */
    protected fun bankFor(vararg needs: TripNeed) {
        val kit = tripKit()
        // A retreat or space trip is never gated, so a supply need asked for during one doesn't get a say in it.
        if (retreat == null && !spaceTrip) tripNeeds += if (needs.isEmpty()) kit?.short(bot).orEmpty() else needs.map { kit?.own(it) ?: it }
        forceBanking = true
    }

    /**
     * Sends the bot to the bank because it must leave: staying is unsafe, or the trip is over. Unlike [bankFor] the trip
     * is always made, whatever the bank holds, since the walk out is the point. It is logged as a retreat so that it
     * isn't taken for a supply trip that came back empty.
     *
     * @param reason Why the bot leaves, for the log.
     */
    protected fun retreatToBank(reason: String) {
        if (retreat == null) bot.log("Retreating to the bank: $reason. activeZone=$activeZone")
        retreat = reason
        tripNeeds.clear()
        forceBanking = true
    }

    /**
     * Sends the bot to the bank to make room or to put away what it gathered, as when the inventory is full or the
     * bot has collected all it wanted. Unlike [bankFor] the trip is always made, as it was before the kit.
     */
    protected fun bankForSpace() {
        spaceTrip = true
        tripNeeds.clear()
        forceBanking = true
    }

    /**
     * Forgets what the trip was for that the bot no longer runs short of, as after a pause in which it got some.
     *
     * @return `false` if the trip was only for such needs, which leaves no reason to make it.
     */
    private fun stillShort(): Boolean {
        if (bankRestockPending || tripNeeds.isEmpty()) return true
        tripNeeds.retainAll { it.isShort(bot) }
        return tripNeeds.isNotEmpty() || tripForFullInventory || bot.inventory.isFull
    }

    /**
     * What the bot carries for this work (see [TripKit]): the one list that says what a bank trip is for. Each trip
     * tops up its [TripNeed.filled] needs after depositing and before [onBankOpen], and a required need the bank can't
     * give runs [onBankCantHelp]. Asked whenever it is needed, so amounts can follow the free space. `null`, the default,
     * leaves the script's supplies to [onBankOpen] and makes every trip as before.
     */
    protected open fun tripKit(): TripKit? = null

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
     * The zone whose bank trip the last pause interrupted. The trip carries on for it when the script resumes.
     */
    private var interruptedBankTrip: SubZone? = null

    /**
     * What the bot had as it left the bank last time, to tell whether it worked before it needed the bank again.
     */
    private var leftBank: BankTripMark? = null

    /**
     * Bank trips in a row that the bot made without having worked since the trip before.
     */
    private var futileBankTrips = 0

    /**
     * Bank attempts in a row that failed outright, since the last one that finished.
     */
    private var failedBankAttempts = 0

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
            return true
        }
        if (!BotJungleCure.avoidWithoutCure(bot, zones)) {
            bot.log("Every candidate zone is in Karamja, and the bot owns no cure for the jungle's poison. Choosing another activity.")
            return true
        }
        if (duration <= Duration.ZERO) return true
        if (!onInit(resumed)) {
            bot.log("Initialization hook returned false. Stopping script.")
            return true
        }

        if (!awaitActionSafety()) return true
        if (!avoidRecentEscape()) {
            bot.log("Every candidate zone is near a recent escape. Stopping script so another activity is chosen.")
            return true
        }
        timestamp = System.currentTimeMillis()

        if (!resumed || !initialPreparationComplete) {
            initialPreparationComplete = false
            bot.log("Initial setup complete. Equipping required gear. candidateZones=${zones.size}")
            val equipmentLocator = equipment()
            if (!awaitActionSafety()) return true
            if (equipmentLocator != null && !equipmentLocator.locateAndEquip { !isPaused() && !isTerminated() }) {
                if (!awaitActionSafety()) return true
                bot.log("Gear required for this script could not be equipped.")
                onEquipmentFailed(equipmentLocator)
                bot.naturalDelay()
            }
            if (!awaitActionSafety()) return true
            bot.log("Starting initial banking.")
            val bankRequested = onBankRequested(true)
            if (!awaitActionSafety()) return true
            val kit = tripKit()
            val short = kit?.short(bot).orEmpty()
            if (bankRequested || short.any { it.filled }) {
                if (kit != null && short.isNotEmpty() && !bot.inventory.isFull &&
                    !kit.worthTrip(bot, short, setOfNotNull(zones.firstOrNull()?.entryItem))) {
                    bot.log("Not going to the bank first: it holds no ${short.joinToString { it.what }}.")
                    onBankCantHelp(short.first())
                    return true
                }
                val deposited = if (kit?.needs.orEmpty().none { it.kept }) handler.banking.travelToBankDepositAll()
                    else handler.banking.travelToBankOpen() && depositForTrip()
                if (!deposited) {
                    bot.log("Initial banking failed. Could not travel to bank and deposit inventory.")
                    return true
                }

                bot.log("Initial bank deposit complete. Running initial banking hook.")
                if (!awaitActionSafety(ActionSafety.NON_COMBAT)) return true
                BotJungleCure.pack(bot, zones)
                if (!fetchTripKit()) return true
                onBankOpen(true)
                bot.log("Initial banking hook complete.")
            } else {
                bot.log("Initial banking skipped. Banking request hook returned false.")
            }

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

        if (forceBanking && activeZone == null) {
            resumeBankTrip()
        }

        // A failed banking attempt keeps forceBanking set. Retry it from here instead of travelling
        // back to the work zone without the supplies that sent us to the bank.
        if (forceBanking && activeZone != null) {
            bankIfNeeded()
            bot.naturalMicroDelay()
            return false
        }


        if (!ensureActiveZone()) {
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

        interruptedZone = activeZone ?: travelZone
        interruptedAt = bot.position
        interruptedBankTrip = if (forceBanking) interruptedZone else null
        cachedBank = null
        activeZone = null
        travelZone = null
        workPosition = null
        onPaused()
    }

    /**
     * A pause clears the active zone. If it came during a bank trip, the trip carries on to that zone's bank instead of
     * walking back to the zone first, unless the bot has since escaped from the zone or can no longer enter it.
     */
    private fun resumeBankTrip() {
        val zone = interruptedBankTrip ?: return
        interruptedBankTrip = null
        if (zone !in zones || zone.entryBlocker(bot) != null) return
        if (!stillShort()) {
            bot.log("Dropping the bank trip the pause interrupted: the bot has what it went for. activeZone=$zone")
            forceBanking = false
            return
        }
        val kit = tripKit()
        // Only an unstarted, deposit-only trip with a kit that covers the whole restock can be discarded. Needs the
        // script withdraws itself, and legacy hooks, may restock supplies that this class has no way to check.
        if (kit != null && kit.coversRestock && retreat == null && tripForFullInventory &&
            !bankRestockPending && tripNeeds.isEmpty() &&
            !bot.inventory.isFull && !kit.carriesDeposit(bot, setOfNotNull(zone.entryItem)) &&
            kit.needs.none { it.isShort(bot) && (it.required || it.banked(bot) > 0) }) {
            bot.log("Dropping the bank trip the pause interrupted: there is nothing left to put away. activeZone=$zone")
            forceBanking = false
            return
        }
        activeZone = zone
        bot.log("Resuming the bank trip the pause interrupted. activeZone=$zone")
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
        val ordered = bot.byRememberedPlaces(zones, resource) { it }
        zones.clear()
        zones.addAll(ordered)
    }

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
                it.index == WEAPON || it.index == AMMUNITION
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
     * Runs after the bot has opened a bank and deposited its inventory during a banking cycle.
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
     * nothing to put away, and at the bank when it has none of a required [TripNeed] of the [tripKit]. The default does
     * the need's [TripNeed.fallback]: it ends the script, and for food the brain gets food next the way the bot's kind
     * does, then resumes the interrupted script (see [BotFood.ranOut]). The trip is already called off when
     * this runs, so an override that carries on doesn't retry it.
     *
     * @param need What the trip was for.
     */
    protected open suspend fun onBankCantHelp(need: TripNeed) {
        need.orElse?.let { it(); return }
        if (need.fallback == TripNeed.Fallback.GET_FOOD && remainingDuration() > Duration.ZERO) BotFood.ranOut(this)
        stop()
    }

    /**
     * Deposits the inventory at an open bank but for [keep] and the [TripNeed.kept] needs of the [tripKit], which stay up
     * to their [TripNeed.fill] so they aren't banked and taken out again. With no such needs this deposits as before.
     *
     * @return `true` if nothing is left to deposit.
     */
    private suspend fun depositForTrip(keep: Set<Int> = emptySet()): Boolean {
        val kept = tripKit()?.needs.orEmpty().filter { it.kept }
        if (!handler.banking.depositInventory(keep + kept.flatMap { it.ids })) return false
        // Asked again after depositing, since fills that follow the free space have grown.
        for (need in tripKit()?.needs.orEmpty().filter { it.kept }) {
            var excess = need.carried(bot) - need.fill
            for (id in need.ids) {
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
     * Tops up the [tripKit] at an open bank. A need the trip was made for counts as required for it.
     *
     * @return `false` if a required need couldn't be filled, after running [onBankCantHelp] for it.
     */
    private suspend fun fetchTripKit(): Boolean {
        val kit = tripKit() ?: return true
        for (need in kit.needs) {
            if (!need.filled) continue
            if (!awaitActionSafety(ActionSafety.NON_COMBAT)) return false
            val filled = need.fetch(bot, handler) { !isPaused() && !isTerminated() }
            if (isPaused() || isTerminated()) return false
            if (!filled && (need.required || need in tripNeeds)) {
                if (need.banked(bot) > 0) {
                    bankAttemptFailed()
                    return false
                }
                bot.log("The bank has no ${need.what} for this trip.")
                forceBanking = false
                onBankCantHelp(need)
                return false
            }
        }
        return true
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
     * @return `true` if selection can continue, or `false` if no zone can be selected or the bot became inactive.
     */
    private suspend fun ensureActiveZone(): Boolean {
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
                zones.addAll(originalZones.filterNot {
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
     * Handles banking when required and starts recovery travel when the bot drifts away from the active zone.
     *
     * If the bot does not need to bank, this method only checks whether the bot has wandered too far from the active
     * zone and starts return travel when possible.
     *
     * If the inventory is full [forceBanking] is set, this method calls [onBankRequested]. Subclasses
     * can return `false` there to delay banking, such as while combat, death, or another action state is still
     * resolving. When banking is allowed, the script resolves a bank from the active zone's parent, falls back to the home
     * bank when needed, deposits the inventory, runs [onBankOpen], then travels back to the active zone.
     */
    private suspend fun bankIfNeeded() {
        if (!awaitActionSafety()) return
        val activeZone = activeZone ?: return
        if (!stillShort()) forceBanking = false
        if (!bot.inventory.isFull && !forceBanking) {
            if (!activeZone.isWithinDistance(bot, 64) && bot.walking.isEmpty) {
                bot.log("Bot is outside active zone after activity cycle. Returning. activeZone=$activeZone")
                travelToZone(activeZone, BankAccess.COINS)
            }
            return
        }

        val wildernessTrip = bot.inWilderness()
        if (!forceBanking && wildernessTrip &&
            handler.banking.noteWildernessItems(wildernessNotingItems()) {
                !isTerminated() && !isPaused() && !forceBanking
            }) {
            if (bankActionReady()) travelToZone(activeZone, BankAccess.NONE)
            return
        }
        if (!isActionSafe() || isTerminated() || isPaused()) return
        if (!bankRestockPending && tripNeeds.isNotEmpty() && !bot.inventory.isFull &&
            !(tripKit() ?: TripKit.EMPTY).worthTrip(bot, tripNeeds, setOfNotNull(activeZone.entryItem))) {
            val need = tripNeeds.first()
            bot.log("Not going to the bank: it holds no ${tripNeeds.joinToString { it.what }}, and the bot carries " +
                        "nothing to put away.")
            forceBanking = false
            onBankCantHelp(need)
            return
        }
        if (!onBankRequested(false)) {
            bot.log(
                "Banking request aborted by hook. inventoryFull=${bot.inventory.isFull}, " +
                        "forceBanking=$forceBanking, activeZone=$activeZone"
            )
            return
        }

        bot.log(
            "Banking required. reason=${retreat?.let { "retreat ($it)" } ?: if (spaceTrip) "space" else if (forceBanking) "forceBanking" else "inventoryFull"}, " +
                    "activeZone=$activeZone"
        )
        if (futileTrip()) {
            bot.log("Ending the script: the last $futileBankTrips bank trips came with no work in between. " +
                        "activeZone=$activeZone")
            stop()
            return
        }

        if (!forceBanking) tripForFullInventory = true
        forceBanking = true
        if (!awaitActionSafety()) return
        val parent = bankParent(activeZone)

        if (wildernessTrip) {
            cachedBank = null
            if (!handler.webWalkTo(SubZone.HOME, bank = BankAccess.NONE)) {
                bankAttemptFailed()
                return
            }
            if (!bankActionReady()) return
            cachedBank = handler.banking.homeBank()
        } else if (cachedBank === chosenBank) {
            cachedBank = null
        }
        chosenBank = null

        val bank = cachedBank
        if (bank != null && !bot.bank.isOpen) {
            val targetPosition = bank.position
            // The cached bank can be a long walk from the far end of a dungeon or the Wilderness.
            val reachable = handler.interactions.approach(bank, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                isActionSafe()
            }
            if (!awaitActionSafety()) return
            // An async result belongs to its original positions. Retry rather than route on a stale result.
            if (bank.position != targetPosition) {
                forceBanking = true
                return
            }
            if (!reachable) {
                bot.log("No web approach confirmed to cached bank. Resolving parent/home route. cachedBank=$bank")
                cachedBank = null
            }
        }

        if (cachedBank == null) {
            bot.log("Choosing a bank of the parent zone. parent=$parent")
            // Travel may leave an attacker; the bank click below waits for peace.
            cachedBank = handler.banking.visit(BankScope.InZone(parent), open = false)
            if (!awaitActionSafety()) return
            chosenBank = cachedBank
        }

        if (cachedBank == null) {
            bot.log("No web trip to a parent bank. Trying its booths directly. parent=$parent, bankCount=${parent.banks.size}")

            // The anchor is a detour when a zone lists an off-site fallback or a bank far from its arrival.
            // Travel straight to those banks rather than visiting the activity hub first.
            val banksElsewhere =
                parent.banks.none { it in parent && it.position.computeLongestDistance(parent.anchor) < 64 }
            if (parent.banks.isNotEmpty() &&
                (banksElsewhere || handler.webWalkTo(zone = parent, bank = BankAccess.COINS))) {
                for (candidate in BankChoice.order(bot, parent.banks)) {
                    if (!awaitActionSafety()) return
                    // Combat activities must be able to leave their attacker before they can click a bank.
                    if (banksElsewhere || !isActionSafe(ActionSafety.NON_COMBAT)) {
                        val reached = handler.interactions.approach(candidate, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                            isActionSafe()
                        }
                        if (!awaitActionSafety()) return
                        if (!reached) {
                            bot.log("No web approach confirmed to parent bank. parent=$parent, bank=$candidate")
                            break
                        }
                    }
                    if (!bankActionReady()) return
                    if (handler.banking.openNative(candidate) { ActionSafety.NON_COMBAT.allows(bot) }) {
                        cachedBank = candidate
                        chosenBank = cachedBank
                        bot.log("Cached candidate selected. parent=$parent, bank=$candidate")
                        break
                    }
                }
            }

            if (cachedBank == null) {
                bot.log("No parent bank could be interacted with. parent=$parent, bankCount=${parent.banks.size}")
                bot.log("Trying to find banking NPC.")
                val npc = world.locator.findNpcs(activeZone.inside, activeZone.area.tileRadius)
                { it.def().actions.any { action -> action.equals("Bank", ignoreCase = true) } }.firstOrNull()
                if (npc != null) {
                    if (!isActionSafe(ActionSafety.NON_COMBAT)) {
                        handler.interactions.approach(npc, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                            isActionSafe()
                        }
                    }
                    if (!bankActionReady()) return
                    bot.log("Banking NPC ${npc.id} found!")
                    if (handler.banking.openNative(npc) { ActionSafety.NON_COMBAT.allows(bot) }) {
                        cachedBank = npc
                        chosenBank = cachedBank
                    }
                }
                if (cachedBank == null) {
                    bot.log("Could not access parent bank anchors. Falling back to home bank. parent=$parent")
                    if (handler.webWalkTo(zone = SubZone.HOME, bank = BankAccess.COINS)) {
                        cachedBank = handler.banking.homeBank()
                        chosenBank = cachedBank
                        bot.log("Home bank fallback result. cachedBank=$cachedBank")
                    } else {
                        bot.log("Home bank fallback failed. Could not travel to home subzone.")
                    }
                }
            }
        }

        if (cachedBank == null) {
            bot.log("Banking aborted because no usable bank was resolved. activeZone=$activeZone")
            forceBanking = true
            bankAttemptFailed()
            return
        }

        if (!bankActionReady()) return
        bot.log("Preparing to interact with bank. cachedBank=$cachedBank, bankOpen=${bot.bank.isOpen}")
        if (!bot.bank.isOpen && !handler.banking.openNative(cachedBank!!) { ActionSafety.NON_COMBAT.allows(bot) }) {
            bot.log("Banking aborted because the bank never opened. Clearing cached bank. cachedBank=$cachedBank")
            cachedBank = null
            forceBanking = true
            bankAttemptFailed()
            return
        }

        if (!bankActionReady()) return
        bankRestockPending = true
        if (depositInventoryWhenBanking && !depositForTrip(setOfNotNull(activeZone.entryItem))) {
            bot.log("Auto-inventory deposit failed. Will retry banking next cycle. activeZone=$activeZone")
            forceBanking = true
            bankAttemptFailed()
            return
        }
        if (!bankActionReady()) return
        bot.log("Running banking hook. initial=false")
        BotJungleCure.pack(bot, listOfNotNull(activeZone))
        if (!fetchTripKit()) return
        if (!bankActionReady()) return
        onBankOpen(false)
        bot.log("Banking hook complete. Returning to active zone. activeZone=$activeZone")
        if (!bankActionReady()) return
        forceBanking = false
        failedBankAttempts = 0
        leftBank = BankTripMark(bot)
        creditWork()

        // Marketplace and portable work tiles are rejoined before the next activity by their own handlers.
        if (BotMarketplace.forZone(activeZone) == null && activeZone !in ProductionZones.PORTABLE)
            travelToZone(activeZone, BankAccess.COINS)
    }

    /**
     * Defers a bank interaction after travel, reachability checks or interface waits become unsafe.
     * Combat scripts may travel away from an attacker, but bank clicks and hooks require peace.
     * The outstanding banking request remains set until the whole cycle can finish safely.
     */
    private fun bankActionReady(): Boolean {
        if (isActionSafe(ActionSafety.NON_COMBAT)) return true
        forceBanking = true
        return false
    }

    /**
     * Counts a bank attempt that failed outright: no bank to use, a click that didn't reach it, a bank that never opened
     * or a deposit that didn't go through. A bot that can't bank after this many tries in a row ends the script.
     */
    private fun bankAttemptFailed() {
        if (++failedBankAttempts < MAX_FAILED_BANK_ATTEMPTS) return
        bot.log("Ending the script: the last $failedBankAttempts bank attempts failed. activeZone=$activeZone")
        stop()
    }

    /**
     * Counts a new bank trip as futile when the bot did no work since it left the bank last time. Whatever sends a bot
     * back to the bank without its supplies, or back before it can use them, ends here instead of looping.
     *
     * @return `true` once [MAX_FUTILE_BANK_TRIPS] futile trips came in a row.
     */
    private fun futileTrip(): Boolean {
        val mark = leftBank ?: return false
        leftBank = null
        futileBankTrips = if (mark.workedSince(bot)) 0 else futileBankTrips + 1
        return futileBankTrips >= MAX_FUTILE_BANK_TRIPS
    }

    /**
     * What a bot has as it leaves the bank. It worked since if it gained experience, or gained items other than by
     * eating: a bite of cake leaves a smaller cake, so food counts as one total.
     */
    private class BankTripMark(bot: Bot) {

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
