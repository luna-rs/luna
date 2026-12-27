package api.bot.webwalk.walk

import api.bot.Suspendable.delay
import api.bot.BotCoroutineContext
import api.bot.GameCoroutineScope
import api.bot.action.BotRoadDanger
import api.bot.bank.BankChoice
import api.bot.bank.BankScope
import api.bot.webwalk.plan.AvoidedGround
import api.bot.webwalk.data.WebWalkDataException
import api.bot.webwalk.data.WebWalkLoader
import api.bot.webwalk.model.BankDefinition
import api.bot.webwalk.model.EdgeType
import api.bot.webwalk.model.WebWalkGraph
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.plan.BankItems
import api.bot.webwalk.plan.BotCapabilities
import api.bot.webwalk.plan.CapabilitySnapshot
import api.bot.webwalk.plan.DoorCrossings
import api.bot.webwalk.plan.PathfinderWalkEstimator
import api.bot.webwalk.plan.RouteHabits
import api.bot.webwalk.plan.Spend
import api.bot.webwalk.plan.StraightLineWalkEstimator
import api.bot.webwalk.plan.WebWalkPlan
import api.bot.webwalk.plan.WebWalkPlanner
import api.bot.webwalk.plan.Withdrawal
import api.bot.webwalk.walk.WebWalker.planAsync
import api.bot.webwalk.walk.WebWalker.planToNearestBankAsync
import api.bot.webwalk.walk.WebWalker.planTrip
import api.bot.webwalk.walk.WebWalker.planner
import api.bot.webwalk.walk.WebWalker.webWalk
import api.bot.webwalk.walk.crossing.CrossingHandlers
import api.bot.webwalk.walk.crossing.WebCrossing
import api.predef.*
import game.content.sailing.ShipRoute
import game.obj.webs.Web
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.path.route.RoutePathfinder
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.seconds

/**
 * Walks bots anywhere in the world: plans a trip, and takes the bot along it, through doors and up ladders.
 *
 * Also plans bounded native walking journeys for the movement navigator.
 *
 * @author Hydrozoa
 */
object WebWalker {

    /**
     * The directory of the files of the web.
     */
    private val DIRECTORY = Path.of("data", "game", "bots", "webwalk")

    /**
     * The web, which is read the first time that it is needed and is shared by all bots. It is not read, and so not kept, while
     * the generated files are missing: a missing file is an empty one to the loader, and an empty web would stay empty.
     */
    private val graph: WebWalkGraph by lazy {
        missingData()?.let { throw WebWalkDataException(listOf(it)) }
        WebWalkLoader.load(DIRECTORY).also(::checkHandlers)
    }

    /**
     * Determines if the generated files of the web are missing, which they are until the server has generated them.
     *
     * @return What to tell the user, or `null` if the files are there.
     */
    private fun missingData(): String? =
        if (Files.exists(DIRECTORY.resolve(WebWalkLoader.WALK_GRAPH))) null
        else "The web-walker data is missing. Start the server to generate it."

    /**
     * The banks of the web, or none while its files are missing. [BankChoice] chooses among them.
     */
    fun banks(): List<BankDefinition> {
        if (!banksLoaded) {
            if (missingData() != null) return emptyList()
            banksLoaded = true
        }
        return graph.banks
    }

    /**
     * Whether the files of the web were found, so that [banks] doesn't look for them again.
     */
    @Volatile
    private var banksLoaded = false

    /**
     * The planner, which is made the first time that it is needed. It reads the web and the collision of the world, and is
     * shared by all bots.
     */
    private val planner: WebWalkPlanner by lazy {
        WebWalkPlanner(graph, PathfinderWalkEstimator(world.collisionManager, doors = DoorCrossings.of(graph)))
    }

    /**
     * Chooses between trips straight to a destination and trips by the bank, with the [planner].
     */
    private val tripPlanner: TripPlanner by lazy { TripPlanner(planner, graph.banks) }

    /**
     * The pool that plans run on. It is small and its own, so that plans don't wait for the path searches of the navigators
     * (and the other way around). Its threads don't keep the server from exiting.
     */
    private val planPool: ExecutorService by lazy {
        val count = AtomicInteger()
        ThreadPoolExecutor(PLANNER_THREADS, PLANNER_THREADS, 0L, TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(MAX_QUEUED_PLANS)) { task ->
            Thread(task, "WebWalkPlanner-${count.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    /**
     * The number of threads that plan trips.
     */
    private const val PLANNER_THREADS = 2

    // Movement plans are already coalesced per bot. Cap the remaining distinct estimates and queued plans too.
    private const val MAX_QUEUED_PLANS = 8192

    private val planQueue = WebWalkPlanQueue<Mob> { planPool.execute(it) }
    private val boundedJourneyPlan = WebWalkPlanQueue.Kind<WebWalkPlan?>("bounded_journey")
    private val sceneJourneyPlanner by lazy { WebWalkPlanner(WebWalkGraph.EMPTY, StraightLineWalkEstimator) }
    private val nativeJourneyPlanner by lazy { WebWalkPlanner(graph, StraightLineWalkEstimator) }
    private val directPlan = WebWalkPlanQueue.Kind<WebWalkPlan?>("direct")
    private val tripPlan = WebWalkPlanQueue.Kind<TripPlan>("trip")
    private val fromBankPlan = WebWalkPlanQueue.Kind<BankStandPlan?>("from_bank")
    private val resupplyPlan = WebWalkPlanQueue.Kind<List<Spend>>("resupply")
    private val nearestBankPlan = WebWalkPlanQueue.Kind<WebWalkPlan?>("nearest_bank")
    private val interactionPlan = WebWalkPlanQueue.Kind<WebWalkPlan?>("interaction")

    /**
     * Current movement goals on the game thread, including walks between planning stages.
     */
    private val walkIntents = IdentityHashMap<Bot, WalkIntent>()

    /**
     * Submits a plan keyed by its captured inputs. An explicit random source keeps its own planning call.
     */
    private fun <T> enqueuePlan(bot: Bot, kind: WebWalkPlanQueue.Kind<T>, inputs: List<Any>,
                                forWalk: Boolean = true, random: Random? = null,
                                plan: () -> T): CompletableFuture<T> {
        if (random == null) return planQueue.submit(bot, kind, inputs, movement = forWalk, plan = plan)
        val queuedAt = WebWalkPlanningEvent.queuedAt()
        return try {
            CompletableFuture.supplyAsync({ WebWalkPlanningEvent.measure(kind.label, queuedAt, plan) }, planPool)
        } catch (failure: RejectedExecutionException) {
            CompletableFuture.failedFuture(failure)
        }
    }

    /**
     * Plans a same-plane native journey off the game thread, using only bounded walking legs. The pathfinder
     * captures the mob's movement strategy and any tile restrictions on the calling game thread. Each mob
     * owns a single queued movement plan.
     */
    @JvmStatic
    fun planBoundedJourneyAsync(mob: Mob, start: Position, destinations: Collection<Position>,
                                finder: RoutePathfinder): CompletableFuture<WebWalkPlan?> {
        val ends = destinations.toList()
        val routePlanner = if (missingData() == null) nativeJourneyPlanner else sceneJourneyPlanner
        return planQueue.submit(mob, boundedJourneyPlan, listOf(start, ends, finder)) {
            routePlanner.planBoundedJourney(start, ends, finder)
        }
    }

    /**
     * Executes a restricted bot journey through the ordinary web-walker executor. Only walking and plain
     * same-plane doors are planned; every walk uses the supplied bounds. No bank or recovery trip is requested.
     * Cancelling the returned future cancels the coroutine and its outstanding navigation.
     */
    fun webWalkBoundedAsync(bot: Bot, destination: Position, finder: RoutePathfinder): CompletableFuture<NavigationResult> =
        GameCoroutineScope.future(BotCoroutineContext(bot)) {
            val result = withAttempts(bot, attempts = 2, disableCombatReflex = false, destination = destination) {
                val start = bot.position
                val routePlanner = if (missingData() == null) nativeJourneyPlanner else sceneJourneyPlanner
                val plan = withTimeoutOrNull(30_000L) {
                    enqueuePlan(bot, boundedJourneyPlan, listOf(start, destination, finder, true)) {
                        routePlanner.planBoundedJourney(start, listOf(destination), finder, allowDoors = true)
                    }.await()
                }
                ensureCurrent()
                if (plan == null) {
                    WebWalkResult(false, "No legal walking journey.", failure = WebWalkFailure.NO_ROUTE)
                } else if (bot.position != start) {
                    WebWalkResult(false, "The journey's start changed.", failure = WebWalkFailure.EXECUTION)
                } else {
                    WebWalkExecutor(bot, bot.actionHandler, destination, pathfinder = finder).execute(plan)
                }
            }
            if (result.success) NavigationResult.REACHED else NavigationResult.DIDNT_REACH
        }

    /**
     * Checks that every crossing of a web has a handler to cross it, and that every ship is of a [ShipRoute], so that a typo
     * in the data or a route that was renamed fails when the web is loaded instead of in the middle of a trip.
     *
     * @param graph The web.
     * @throws WebWalkDataException If a crossing names a handler, or a ship a route, that doesn't exist.
     */
    fun checkHandlers(graph: WebWalkGraph) {
        val routes = ShipRoute.entries.map { it.name }.toSet()
        val problems = graph.edges.filter { it.type == EdgeType.CROSSING }
            .mapNotNull { it.action?.handler }.distinct().filter { CrossingHandlers.forId(it) == null }
            .map { "crossing handler '$it' does not exist, the handlers are ${CrossingHandlers.ids}" } +
                graph.edges.filter { it.type == EdgeType.SHIP }
                    .mapNotNull { it.action?.key }.distinct().filter { it !in routes }
                    .map { "ship route '$it' does not exist, the routes are $routes" }
        if (problems.isNotEmpty()) {
            throw WebWalkDataException(problems)
        }
    }

    /**
     * Finds the route habits of a bot, which only depend on its name and personality, so that they are the same every
     * time it is asked and after every login. Must be called on the game thread, because it reads the bot.
     *
     * @param bot The bot.
     * @return The bot's route habits.
     */
    private fun habitsOf(bot: Bot): RouteHabits =
        RouteHabits.of(bot.username, bot.personality.intelligence, bot.personality.dexterity)

    /**
     * Plans a trip for a bot, without taking it, on the thread that calls it. Must be called on the game thread, because it
     * reads the bot as it is. Prefer [planAsync], which doesn't hold up the game thread.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param random Where the variation of the route comes from.
     * @return The trip, or `null` if the bot can't get there.
     */
    fun plan(bot: Bot, destination: Position, random: Random = Random()): WebWalkPlan? =
        planner.plan(bot.position,
                     destination,
                     BotCapabilities.snapshot(bot, graph.teleports),
                     bot.personality.intelligence,
                     random,
                     habits = habitsOf(bot))

    /**
     * Plans a trip for a bot to the nearest bank, without taking it, on the thread that calls it. Must be called on the game
     * thread, because it reads the bot as it is. Prefer [planToNearestBankAsync], which doesn't hold up the game thread.
     *
     * @param bot The bot.
     * @param random Where the variation of the route comes from.
     * @return The trip, or `null` if the bot can't get to a bank.
     */
    fun planToNearestBank(bot: Bot, random: Random = Random()): WebWalkPlan? {
        val banks = BankChoice.candidates(bot, BankScope.Anywhere)
        return planner.planToNearestBank(bot.position,
                                         BotCapabilities.snapshot(bot, graph.teleports),
                                         bot.personality.intelligence,
                                         random,
                                         habits = habitsOf(bot),
                                         banks = banks,
                                         preferences = BankChoice.preferences(bot, banks))
    }

    /**
     * Plans a trip for a bot, without taking it, on the pool of the planner. Must be called on the game thread, because the
     * bot is read as it is now, and the search is done on the position and the capabilities that it has now.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param random Where the variation of the route comes from, or `null` to share matching requests.
     * @return A future of the trip, or of `null` if the bot can't get there. It is completed on a thread of the pool, so
     * code that has to run on the game thread should continue on [io.luna.game.GameService.gameExecutor].
     */
    fun planAsync(bot: Bot, destination: Position, random: Random? = null): CompletableFuture<WebWalkPlan?> =
        planAsync(bot, destination, random, forWalk = false)

    private fun planAsync(bot: Bot, destination: Position, random: Random?, forWalk: Boolean): CompletableFuture<WebWalkPlan?> {
        // The web and the planner are made here the first time, on the game thread, rather than on the pool.
        val planner = planner
        val start = bot.position
        val snapshot = BotCapabilities.snapshot(bot, graph.teleports)
        val intelligence = bot.personality.intelligence
        val habits = habitsOf(bot)
        return enqueuePlan(bot, directPlan, listOf(start, destination, snapshot, intelligence, habits), forWalk, random) {
            planner.plan(start, destination, snapshot, intelligence, random ?: Random(), habits = habits)
        }
    }

    /**
     * Estimates teleport supplies for a delivery and the trip back to a bank or store.
     * Only the captured bank stock is available for extra travel supplies. Each walk still
     * plans from the actual inventory when it starts.
     */
    internal fun resupplyTeleports(bot: Bot, destination: Position, store: Position?,
                                   banked: BankItems, view: BankView, reserve: Int): CompletableFuture<List<Spend>> {
        val planner = planner
        val start = bot.position
        val all = BotCapabilities.snapshot(bot, graph.teleports, bank = BankAccess.ALL, banked = banked)
        // A faster spell that cannot fit should not hide a usable ring.
        val fits = all.teleportSpends.filterValues { cost ->
            BankWithdrawal.choose(view, Withdrawal(cost, cost), reserve) != null
        }
        if (fits.isEmpty()) return CompletableFuture.completedFuture(emptyList())
        val snapshot = all.copy(usableTeleports = fits.keys + (all.usableTeleports - all.teleportSpends.keys),
            teleportSpends = fits)
        val habits = habitsOf(bot)
        val banks = if (store == null) BankChoice.candidates(bot, BankScope.Anywhere) else emptyList()
        val preferences = if (banks.isEmpty()) emptyMap() else BankChoice.preferences(bot, banks)
        val inputs = listOf(start, destination, store ?: Unit, snapshot, habits, banks.map { it.id }, preferences)
        return enqueuePlan(bot, resupplyPlan, inputs, forWalk = false) {
            val outbound = planner.plan(start, destination, snapshot, refine = false, habits = habits)
            val inbound = if (store != null) {
                planner.plan(destination, store, snapshot, refine = false, habits = habits)
            } else {
                planner.planToNearestBank(destination, snapshot, refine = false, habits = habits,
                    banks = banks, preferences = preferences)
            }
            listOfNotNull(outbound, inbound).flatMap { route ->
                route.legs.mapNotNull { leg -> leg.teleport?.let { snapshot.teleportSpends[it.id] } }
            }
        }
    }

    /**
     * Chooses a trip for a bot, without taking it, on the pool of the planner: straight to the destination with what it
     * carries, or by its nearest bank to withdraw what the rest of the trip spends, whichever costs less (see
     * [TripPlanner]). Must be called on the game thread, because the bot and its bank are read as they are now.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param bank The most of the bank that the trip may use. [BankAccess.NONE] plans with what the bot carries only.
     * @param random Where the variation of the route comes from, or `null` to share matching requests.
     * @return A future of the trip. It is completed on a thread of the pool, so code that has to run on the game thread
     * should continue on [io.luna.game.GameService.gameExecutor].
     */
    fun planTrip(bot: Bot, destination: Position, bank: BankAccess = BankAccess.ALL,
                 random: Random? = null): CompletableFuture<TripPlan> =
        planTrip(bot, destination, bank, random, forWalk = false)

    private fun planTrip(bot: Bot, destination: Position, bank: BankAccess, random: Random?,
                         forWalk: Boolean): CompletableFuture<TripPlan> {
        val trips = tripPlanner
        val start = bot.position
        // The bank is copied once, for the view and every snapshot.
        val banked = if (bank == BankAccess.NONE) BankItems.EMPTY else BankItems.of(bot)
        val view = if (bank == BankAccess.NONE) BankView() else BankWithdrawal.view(bot, banked)
        val carried = BotCapabilities.snapshot(bot, graph.teleports)
        val tiers = LinkedHashMap<BankAccess, CapabilitySnapshot>()
        for (access in listOf(BankAccess.ALL, BankAccess.COINS)) {
            if (access <= bank) {
                tiers[access] = BotCapabilities.snapshot(bot, graph.teleports, bank = access, banked = banked)
            }
        }
        val expected = expected(bot, destination, carried, tiers[BankAccess.ALL])
        val intelligence = bot.personality.intelligence
        val habits = habitsOf(bot)
        val banks = if (tiers.isEmpty()) emptyMap() else
            BankChoice.preferences(bot, BankChoice.candidates(bot, BankScope.Anywhere))
        val inputs = listOf(start, destination, bank, carried, tiers, view, intelligence, expected, habits, banks)
        return enqueuePlan(bot, tripPlan, inputs, forWalk, random) {
            trips.plan(start, destination, carried, tiers, view, intelligence, random ?: Random(), expected, habits, banks)
        }
    }

    /**
     * Finds the conditions that a bot should meet at [destination] and doesn't yet, but that its bank can give it, such
     * as a knife for a zone with a web in it (see [WebCrossing.expected]). A bot whose bank can't give it a knife
     * either wants one, so that it buys one when it next goes shopping.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param carried What the bot can do with what it carries.
     * @param all What it can do with its bank, or `null` if the trip may not withdraw from it.
     * @return The conditions that the trip should withdraw for.
     */
    private fun expected(bot: Bot,
                         destination: Position,
                         carried: CapabilitySnapshot,
                         all: CapabilitySnapshot?): Set<String> {
        val unmet = WebCrossing.expected(destination) - carried.flags
        if (unmet.isEmpty() || all != null && all.flags.containsAll(unmet)) {
            return unmet
        }
        if (bot.bank.computeAmountForId(Web.KNIFE) == 0) {
            bot.log("WebWalk: a web is expected near $destination and the bot can't cut it, so it wants a knife.")
            bot.preferences.addWantedItem(Web.KNIFE, 1)
        }
        return emptySet()
    }

    /**
     * Plans the trip from the bank that a bot is at, and works out what it would withdraw, on the pool of the planner. Must
     * be called on the game thread, because the bot and its bank are read as they are now.
     *
     * @param bot The bot, at the stand of the bank.
     * @param destination Where it is going.
     * @param access How much of the bank the trip counts.
     * @return A future of the trip from the bank, or of `null` if there is none.
     */
    private fun planFromBankAsync(bot: Bot,
                                  destination: Position,
                                  access: BankAccess): CompletableFuture<BankStandPlan?> {
        val trips = tripPlanner
        val stand = bot.position
        // The bank is copied again, as it is now, once for the view and the snapshot.
        val banked = BankItems.of(bot)
        val view = BankWithdrawal.view(bot, banked)
        val carried = BotCapabilities.snapshot(bot, graph.teleports)
        val snapshot = BotCapabilities.snapshot(bot, graph.teleports, bank = access, banked = banked)
        val expected = (WebCrossing.expected(destination) - carried.flags).filter { it in snapshot.flags }.toSet()
        val intelligence = bot.personality.intelligence
        val habits = habitsOf(bot)
        val inputs = listOf(stand, destination, access, snapshot, carried, view, intelligence, expected, habits)
        return enqueuePlan(bot, fromBankPlan, inputs) {
            trips.fromBank(stand, destination, snapshot, carried, view, intelligence, expected = expected, habits = habits)
        }
    }

    /**
     * Plans a trip for a bot to the nearest bank, without taking it, on the pool of the planner. Must be called on the game
     * thread, because the bot is read as it is now, and the search is done on the position and the capabilities that it has now.
     *
     * @param bot The bot.
     * @param random Where the variation of the route comes from, or `null` to share matching requests.
     * @return A future of the trip, or of `null` if the bot can't get to a bank. It is completed on a thread of the pool, so
     * code that has to run on the game thread should continue on [io.luna.game.GameService.gameExecutor].
     */
    fun planToNearestBankAsync(bot: Bot, random: Random? = null): CompletableFuture<WebWalkPlan?> =
        planToBankAsync(bot, BankChoice.candidates(bot, BankScope.Anywhere), random, forWalk = false)

    /**
     * Plans a trip to the bank that a bot would choose among some banks (see [BankChoice]), on the pool of the planner.
     * Must be called on the game thread, because what the bot likes is read from it and the banks around it as they are now.
     */
    private fun planToBankAsync(bot: Bot, banks: List<BankDefinition>, random: Random?, forWalk: Boolean,
                                preferences: Map<Position, Double> = BankChoice.preferences(bot, banks)):
        CompletableFuture<WebWalkPlan?> {
        val planner = planner
        val start = bot.position
        val snapshot = BotCapabilities.snapshot(bot, graph.teleports)
        val intelligence = bot.personality.intelligence
        val habits = habitsOf(bot)
        val inputs = listOf(start, snapshot, intelligence, habits, banks.map { it.id }, preferences)
        return enqueuePlan(bot, nearestBankPlan, inputs, forWalk, random) {
            planner.planToNearestBank(start, snapshot, intelligence, random ?: Random(), habits = habits, banks = banks,
                                      preferences = preferences)
        }
    }

    /**
     * Loads the web and makes the planner now, so that the first bot to walk doesn't hold up the game thread while it is read.
     * Must be called on the game thread, because the planner reads the collision of the world. Does nothing if it was done
     * already.
     */
    fun warmUp() {
        planner
        nativeJourneyPlanner
    }

    /**
     * Determines if a position is close enough to a destination, which is on the same plane and within a number of tiles.
     *
     * @param position The position.
     * @param destination The destination.
     * @param radius How close, in tiles, is close enough.
     * @return `true` if it is.
     */
    fun isWithin(position: Position, destination: Position, radius: Int): Boolean =
        position.z == destination.z && position.computeLongestDistance(destination) <= radius

    /**
     * Walks a bot to a destination. Must be called from a bot script, on the game thread. The trip is planned on the pool of
     * the planner while the script waits, and the walk carries on on the game thread. Returns at once if the bot is within
     * the radius already.
     *
     * If a walk fails and there are attempts left, the bot plans again from wherever it has got to, because it may have
     * been held up on the way, such as at a door that somebody else was using.
     *
     * The trip may go by the nearest bank first, to withdraw the coins, runes or teleport jewellery that the rest of it
     * spends, when that costs less than the trip with what the bot carries (see [planTrip]). At the bank, the trip is planned
     * again before anything is withdrawn, and the bank is only opened if that trip needs something from it.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param radius How close to the destination, in tiles on the same plane, is close enough.
     * @param attempts How many times to try, which is at least 1. Recovery-enabled trips always try at least twice before teleporting.
     * @param bank The most of the bank that the trip may withdraw. [BankAccess.NONE] never goes to the bank.
     * @param fallback Whether to allow one awaited recovery after all attempts fail.
     * @param onRetry Called just before starting a retry.
     * @return How it went, which is that of the last attempt.
     */
    suspend fun webWalk(bot: Bot, destination: Position, radius: Int = 0, attempts: Int = 1,
                        bank: BankAccess = BankAccess.ALL, fallback: Boolean = true,
                        onRetry: (() -> Unit)? = null): WebWalkResult {
        require(attempts >= 1) { "attempts must be at least 1, was $attempts" }
        if (isWithin(bot.position, destination, radius)) {
            supersedeWalk(bot)
            return WebWalkResult(true, "Already at the destination.")
        }
        missingData()?.let { return WebWalkResult(false, it) }
        return withAttempts(bot, attempts, fallback = fallback, destination = destination, radius = radius, onRetry = onRetry) {
            walkOnce(bot, destination, radius, bank, this)
        }
    }

    /**
     * Routes to the cheapest reachable interaction stand with the existing graph and carried resources.
     * A set of collision-checked stands avoids routing onto a solid object's own tile or accepting a
     * nearby tile on the wrong side of a wall. Interaction approaches never detour through a bank or use recovery teleports.
     */
    suspend fun webWalkToAny(bot: Bot, destinations: Collection<Position>): WebWalkResult {
        val stands = destinations.distinct()
        if (stands.isEmpty()) return WebWalkResult(false, "No valid interaction stands.")
        if (bot.position in stands) {
            supersedeWalk(bot)
            return WebWalkResult(true, "Already at an interaction stand.")
        }
        missingData()?.let { return WebWalkResult(false, it) }
        return withAttempts(bot, 1, disableCombatReflex = false, goal = stands) {
            val activePlanner = planner
            val start = bot.position
            val snapshot = BotCapabilities.snapshot(bot, graph.teleports)
            val intelligence = bot.personality.intelligence
            val habits = habitsOf(bot)
            val plan = try {
                enqueuePlan(bot, interactionPlan, listOf(start, stands, snapshot, intelligence, habits)) {
                    activePlanner.planToNearest(start, stands, snapshot, intelligence, habits = habits)
                }.await().also { ensureCurrent() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Could not plan an interaction approach for ${bot.username}!", e)
                return@withAttempts WebWalkResult(false, "Could not plan the approach: $e")
            } ?: return@withAttempts WebWalkResult(false,
                                                  "No trip to an interaction stand.", failure = WebWalkFailure.NO_ROUTE)
            val destination = plan.destination ?: start
            follow(bot, plan, destination, 0)
        }
    }

    /**
     * Walks a bot to the nearest bank, which is the one that the cheapest trip ends at. Must be called from a bot script, on
     * the game thread. It is walked like any other trip, see [webWalk], and the bank that the bot is sent to is in the result.
     * Returns at once if the bot is within the radius of a bank already.
     *
     * The bot ends up on the [api.bot.webwalk.model.BankDefinition.stand] tile of the bank, which is in front of the booth
     * and not behind the counter. The trip is planned with what the bot carries, and never makes a bank detour itself.
     *
     * @param bot The bot.
     * @param radius How close to the tile in front of a booth, in tiles on the same plane, is close enough.
     * @param attempts How many times to try, which is at least 1. A new attempt plans again, and may pick another bank.
     * @param fallback Whether to allow recovery after at least two attempts, to the last planned bank stand.
     * @param onRetry Called just before starting a retry.
     * @return How it went, which is that of the last attempt. [WebWalkResult.bank] is the bank that was walked to.
     */
    suspend fun webWalkToNearestBank(bot: Bot,
                                     radius: Int = 0,
                                     attempts: Int = 1,
                                     fallback: Boolean = true,
                                     onRetry: (() -> Unit)? = null): WebWalkResult =
        webWalkToBank(bot, BankScope.Anywhere, radius, attempts, fallback, onRetry)

    /**
     * Walks a bot to the bank it chooses among those of [scope] (see [BankChoice]), as [webWalkToNearestBank] does. Returns at
     * once if the bot is at a free bank of the scope already. Once there, the bot moves to a free booth of the same bank if
     * someone else is at its own.
     *
     * @param bot The bot.
     * @param scope Which banks it may use.
     * @param radius How close to the tile in front of a booth, in tiles on the same plane, is close enough.
     * @param attempts How many times to try, which is at least 1. A new attempt chooses again.
     * @param fallback Whether to allow recovery after at least two attempts, to the last planned bank stand.
     * @param onRetry Called just before starting a retry.
     * @return How it went, which is that of the last attempt. [WebWalkResult.bank] is the bank that was walked to.
     */
    suspend fun webWalkToBank(bot: Bot,
                              scope: BankScope,
                              radius: Int = 0,
                              attempts: Int = 1,
                              fallback: Boolean = true,
                              onRetry: (() -> Unit)? = null): WebWalkResult {
        require(attempts >= 1) { "attempts must be at least 1, was $attempts" }
        missingData()?.let { return WebWalkResult(false, it) }
        val banks = BankChoice.candidates(bot, scope)
        if (banks.isEmpty()) {
            return WebWalkResult(false, "No bank of $scope is in the web.", failure = WebWalkFailure.NO_ROUTE)
        }
        BankChoice.standingAt(bot, banks, radius)?.let {
            supersedeWalk(bot)
            return WebWalkResult(true, "Already at a bank.", bank = it)
        }
        return withAttempts(bot, attempts, fallback = fallback, radius = radius,
            goal = nearestBankPlan to scope, onRetry = onRetry) {
            walkToBankOnce(bot, banks, scope, radius, this)
        }
    }

    private suspend fun supersedeWalk(bot: Bot) {
        val inherited = coroutineContext[WalkIntent]
        if (inherited?.bot === bot) {
            inherited.ensureCurrent()
            return
        }
        walkIntents.remove(bot)?.let {
            it.superseded = true
            BankChoice.release(bot, it)
        }
        planQueue.supersede(bot)
    }

    /**
     * Keeps retries and bank stages attached to the movement goal that started them.
     *
     * @author lare96
     */
    internal class WalkIntent(val bot: Bot, val goal: Any) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<WalkIntent>

        var callers = 0
        var superseded = false

        fun ensureCurrent() {
            if (superseded) throw WebWalkPlanSupersededException()
        }
    }

    /**
     * Tries a walk a number of times. Zone travel can hold the combat reflex; interaction approaches retain it. A walk
     * that holds it answers monsters itself (see [BotRoadDanger.fightsOnRoad]), unless the script already held it.
     *
     * @param bot The bot.
     * @param attempts How many times to try.
     * @param disableCombatReflex Whether this travel owns suppression of the combat reflex.
     * @param fallback Whether terminal route failure can use recovery, after at least two attempts.
     * @param destination The final trip destination, or null to use the bank selected by the last attempt.
     * @param radius How close to the destination is close enough.
     * @param goal The movement target, including an ordered list of stands for an interaction.
     * @param onRetry Called just before starting a retry.
     * @param walk Walks once without teleport recovery.
     * @return How it went, which is that of the last attempt.
     */
    internal suspend fun withAttempts(bot: Bot, attempts: Int, disableCombatReflex: Boolean = true,
                                     fallback: Boolean = false, destination: Position? = null, radius: Int = 0,
                                     goal: Any = destination ?: nearestBankPlan,
                                     onRetry: (() -> Unit)? = null,
                                     walk: suspend WalkIntent.() -> WebWalkResult): WebWalkResult {
        val inherited = coroutineContext[WalkIntent]?.takeIf { it.bot === bot }
        val intent = inherited ?: retainWalk(bot, goal)
        intent.callers++
        val limit = if (fallback) maxOf(2, attempts) else attempts
        if (disableCombatReflex) bot.reflex.beginWebWalk()
        try {
            // A leg can use an interaction approach, for example when opening the bank after reaching its stand.
            return withContext(intent) { intent.tryWalk(limit, fallback, destination, radius, onRetry, walk) }
                .also(::recordWalkOutcome)
        } catch (e: WebWalkPlanSupersededException) {
            return WebWalkResult(false, e.message.orEmpty(), failure = WebWalkFailure.INTERRUPTED).also(::recordWalkOutcome)
        } catch (e: CancellationException) {
            WebWalkOutcomeEvent.record("cancelled")
            throw e
        } finally {
            if (disableCombatReflex) bot.reflex.endWebWalk()
            if (--intent.callers == 0) {
                BankChoice.release(bot, intent)
                if (walkIntents[bot] === intent) walkIntents.remove(bot)
            }
        }
    }

    private fun retainWalk(bot: Bot, goal: Any): WalkIntent {
        val previous = walkIntents[bot]
        if (previous?.goal == goal) return previous
        val active = WalkIntent(bot, goal)
        walkIntents[bot] = active
        if (previous != null) {
            previous.superseded = true
            BankChoice.release(bot, previous)
            planQueue.supersede(bot)
        }
        return active
    }

    private suspend fun WalkIntent.tryWalk(limit: Int, fallback: Boolean, destination: Position?, radius: Int,
                                           onRetry: (() -> Unit)?,
                                           walk: suspend WalkIntent.() -> WebWalkResult): WebWalkResult {
        var attempt = 1
        while (true) {
            ensureCurrent()
            if (attempt > 1) onRetry?.invoke()
            val result = walk()
            ensureCurrent()
            if (result.success || result.failure == WebWalkFailure.INTERRUPTED) return result
            BankChoice.release(bot, this)
            if (attempt >= limit) {
                bot.log("WebWalk: all $limit attempts failed. ${result.message}")
                val target = destination ?: result.bank?.stand
                return if (fallback && target != null && result.bank?.questBank?.passes(bot) != false) {
                    WebWalkRecovery.recover(bot, target, radius, result).also { ensureCurrent() }
                } else result
            }
            bot.log("WebWalk: attempt $attempt of $limit failed, planning again. ${result.message}")
            attempt++
            delay(1.seconds, 3.seconds)
        }
    }

    private fun recordWalkOutcome(result: WebWalkResult) {
        WebWalkOutcomeEvent.record(if (result.success) "success" else result.failure?.name ?: "failure")
    }

    /**
     * Chooses a trip and takes the bot along it once, with the combat reflex already disabled by the caller.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param radius How close to the destination, in tiles on the same plane, is close enough.
     * @param bank The most of the bank that the trip may withdraw.
     * @return How it went.
     */
    private suspend fun walkOnce(bot: Bot,
                                 destination: Position,
                                 radius: Int,
                                 bank: BankAccess,
                                 intent: WalkIntent): WebWalkResult {
        val trip = try {
            planTrip(bot, destination, bank, random = null, forWalk = true).await().also { intent.ensureCurrent() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Could not plan a web walk for ${bot.username}!", e)
            return WebWalkResult(false, "Could not plan the trip: $e")
        }
        return when (trip) {
            is TripPlan.NoTrip -> WebWalkResult(false, trip.reason, failure = WebWalkFailure.NO_ROUTE)
            is TripPlan.Direct -> {
                trip.turnedDown?.let { bot.log("WebWalk: not going by the bank, ${compare(it)}.") }
                follow(bot, trip.plan, destination, radius)
            }

            is TripPlan.ViaBank -> walkByBank(bot, trip, destination, radius, intent)
        }
    }

    /**
     * Takes the bot along a trip by its bank: to the bank, then plans the trip from there again, withdraws what it needs if
     * it needs anything, and takes it. If something goes wrong on the way to the bank or at it, the bot takes the trip with
     * what it carries instead.
     *
     * @param bot The bot.
     * @param trip The trip by the bank.
     * @param destination Where it is going.
     * @param radius How close to the destination, in tiles on the same plane, is close enough.
     * @return How it went.
     */
    private suspend fun walkByBank(bot: Bot,
                                   trip: TripPlan.ViaBank,
                                   destination: Position,
                                   radius: Int,
                                   intent: WalkIntent): WebWalkResult {
        if (trip.bank.questBank?.passes(bot) == false) {
            return walkCarried(bot, destination, radius, "the bank is unavailable", intent)
        }
        bot.log("WebWalk: going by the bank ${trip.bank.id} (${trip.access}), ${compare(trip)}.")
        BankChoice.log(bot, trip.bank, null, BankScope.Anywhere)
        BankChoice.claim(bot, trip.bank, intent)
        val reached = follow(bot, trip.toBank, trip.bank.stand, 0)
        intent.ensureCurrent()
        if (reached.failure == WebWalkFailure.INTERRUPTED) return reached
        val toBank = if (reached.success) settle(bot, trip.bank, BankScope.Anywhere, 0, intent, reached) else reached
        intent.ensureCurrent()
        if (toBank.failure == WebWalkFailure.INTERRUPTED) return toBank
        if (!toBank.success) {
            return walkCarried(bot, destination, radius, "could not get to the bank: ${toBank.message}", intent)
        }
        val bank = toBank.bank ?: trip.bank

        // The trip from the bank is planned again, with the bot and its bank as they are now, before anything is withdrawn.
        val fromBank = try {
            planFromBankAsync(bot, destination, trip.access).await().also { intent.ensureCurrent() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Could not plan a web walk from a bank for ${bot.username}!", e)
            return WebWalkResult(false, "Could not plan the trip from the bank: $e")
        } ?: return walkCarried(bot, destination, radius, "there is no trip from the bank", intent)
        bot.log("WebWalk: from the bank: ${fromBank.plan}")

        val withdrawal = fromBank.withdrawal
        if (withdrawal == null) {
            bot.log("WebWalk: the trip from the bank needs nothing from it, so the bank isn't opened.")
            BankChoice.release(bot, intent)
            return follow(bot, fromBank.plan, destination, radius)
        }
        val items = fromBank.items ?: return walkCarried(bot, destination, radius,
                                                         "${TripPlanner.describe(withdrawal.required)} from the bank doesn't fit in the inventory",
                                                         intent)

        val handler = bot.actionHandler
        val opened = BankWithdrawal.openBank(bot, handler, bank)
        intent.ensureCurrent()
        if (!opened) {
            return walkCarried(bot, destination, radius, "could not open the bank", intent)
        }
        BankChoice.release(bot, intent)
        val withdrawn = BankWithdrawal.withdraw(bot, handler, items)
        handler.widgets.clickCloseInterface()
        bot.log("WebWalk: withdrew ${withdrawn.joinToString { "${it.amount} x ${itemName(it.id)}" }}.")
        intent.ensureCurrent()

        // The withdrawal only moved items from the bank to the inventory, so the trip from the bank still holds.
        val short = fromBank.needs.withdrawal(BotCapabilities.snapshot(bot, graph.teleports))
        if (short != null) {
            return walkCarried(bot, destination, radius,
                               "still short of ${TripPlanner.describe(short.required)} after the bank", intent).copy(withdrawn = withdrawn)
        }
        return follow(bot, fromBank.plan, destination, radius).copy(withdrawn = withdrawn)
    }

    /**
     * Plans the trip with what the bot carries, after a trip by the bank didn't work out, and takes it.
     *
     * @param bot The bot.
     * @param destination Where it is going.
     * @param radius How close to the destination, in tiles on the same plane, is close enough.
     * @param why Why the trip by the bank didn't work out.
     * @return How it went.
     */
    private suspend fun walkCarried(bot: Bot,
                                    destination: Position,
                                    radius: Int,
                                    why: String,
                                    intent: WalkIntent): WebWalkResult {
        intent.ensureCurrent()
        BankChoice.release(bot, intent)
        bot.log("WebWalk: $why, so the trip is made with what the bot carries.")
        val plan = try {
            planAsync(bot, destination, random = null, forWalk = true).await().also { intent.ensureCurrent() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Could not plan a web walk for ${bot.username}!", e)
            return WebWalkResult(false, "Could not plan the trip: $e")
        } ?: return WebWalkResult(false,
                                  "No trip from ${bot.position} to $destination with what the bot carries: $why.", failure = WebWalkFailure.NO_ROUTE)
        return follow(bot, plan, destination, radius)
    }

    /**
     * Describes how a trip by the bank compares with the trip without it, for the log, with the costs that were compared.
     */
    private fun compare(trip: TripPlan.ViaBank): String {
        val direct = trip.comparedWith?.let { "%.1f".format(it.cost) } ?: "none"
        return "by the bank ${"%.1f".format(trip.cost)} (with ${planner.costs.bankTicks} at the bank) vs direct $direct"
    }

    /**
     * Plans a trip to the nearest bank and takes the bot along it once, with the combat reflex already disabled by the caller.
     *
     * @param bot The bot.
     * @param radius How close to the tile in front of the booth, in tiles on the same plane, is close enough.
     * @return How it went.
     */
    private suspend fun walkToBankOnce(bot: Bot, banks: List<BankDefinition>, scope: BankScope, radius: Int,
                                       intent: WalkIntent): WebWalkResult {
        val preferences = BankChoice.preferences(bot, banks)
        BankChoice.intend(bot, banks, preferences, intent)
        val plan = try {
            planToBankAsync(bot, banks, random = null, forWalk = true, preferences).await().also { intent.ensureCurrent() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Could not plan a web walk to a bank for ${bot.username}!", e)
            return WebWalkResult(false, "Could not plan the trip: $e")
        } ?: return WebWalkResult(false, "No trip from ${bot.position} to a bank.", failure = WebWalkFailure.NO_ROUTE)

        val end = plan.destination ?: bot.position
        val bank = banks.firstOrNull { it.stand == end && it.questBank?.passes(bot) != false }
            ?: return WebWalkResult(false,
                                    "No accessible bank at $end.",
                                    plan)
        BankChoice.log(bot, bank, preferences, scope)
        BankChoice.claim(bot, bank, intent)
        val result = follow(bot, plan, bank.stand, radius)
        intent.ensureCurrent()
        if (result.success && bank.questBank?.passes(bot) == false) {
            return WebWalkResult(false, "The bank at $end is unavailable.", plan)
        }
        if (!result.success) {
            return result.copy(bank = bank)
        }
        return settle(bot, bank, scope, radius, intent, result)
    }

    /**
     * Looks again at a bank once a bot has walked to it, and moves it to a free booth of the same bank if someone else is
     * standing at its own (see [BankChoice.onArrival]).
     *
     * @param bot The bot, at the stand of [bank].
     * @param bank The bank it walked to.
     * @param radius How close to the stand is close enough.
     * @param intent The walk.
     * @param arrived How the walk to [bank] went.
     * @return How it went, with the bank the bot is at.
     */
    private suspend fun settle(bot: Bot, bank: BankDefinition, scope: BankScope, radius: Int, intent: WalkIntent,
                               arrived: WebWalkResult, looks: Int = 2): WebWalkResult {
        if (bank.questBank?.passes(bot) == false) {
            return WebWalkResult(false, "The bank at ${bank.stand} is unavailable.", arrived.plan)
        }
        val free = BankChoice.onArrival(bot, bank, scope)
        if (free === bank || looks <= 0) {
            return arrived.copy(bank = bank)
        }
        BankChoice.claim(bot, free, intent)
        val plan = try {
            planAsync(bot, free.stand, random = null, forWalk = true).await().also { intent.ensureCurrent() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val moved = plan?.let { follow(bot, it, free.stand, radius) }
        intent.ensureCurrent()
        if (moved?.failure == WebWalkFailure.INTERRUPTED) return moved
        // Someone may have got to the free booth first, so the bot looks once more.
        if (moved?.success == true && free.questBank?.passes(bot) != false) {
            return settle(bot, free, scope, radius, intent, moved, looks - 1)
        }
        if (isWithin(bot.position, bank.stand, radius) && bank.questBank?.passes(bot) != false) {
            BankChoice.claim(bot, bank, intent)
            return arrived.copy(bank = bank)
        }
        if (free.questBank?.passes(bot) == false) {
            return WebWalkResult(false, "The alternate booth is unavailable.", moved?.plan)
        }
        return moved?.copy(bank = free) ?: WebWalkResult(false, "No route to the alternate booth.", bank = free,
                                                        failure = WebWalkFailure.NO_ROUTE)
    }

    /**
     * Takes the bot along a plan, with the combat reflex already disabled by the caller. A bot whose walk crosses the
     * reach of monsters that killed it walks up to them and runs past them (see [BotRoadDanger.dangerGround]).
     *
     * @param bot The bot.
     * @param plan The trip.
     * @param destination Where the trip ends.
     * @param radius How close to the destination, in tiles on the same plane, is close enough.
     * @return How it went.
     */
    private suspend fun follow(bot: Bot, plan: WebWalkPlan, destination: Position, radius: Int): WebWalkResult {
        bot.log("WebWalk: $plan")
        bot.actionHandler.widgets.clickRunning(true)
        val danger = if (bot.reflex.managesRoadTravel(bot)) BotRoadDanger.dangerGround(bot) else AvoidedGround.NONE
        val result = WebWalkExecutor(bot, bot.actionHandler, destination, radius, danger).execute(plan)
        bot.log("WebWalk: ${result.message}")
        return result
    }
}
