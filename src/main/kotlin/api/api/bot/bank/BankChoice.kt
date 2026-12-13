package api.bot.bank

import api.bot.webwalk.model.BankDefinition
import api.bot.webwalk.walk.WebWalker
import api.bot.zone.SubZone
import api.bot.zone.Zone
import io.luna.game.model.Entity
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import java.util.Collections
import java.util.Random
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Where every bot decides which bank, and which booth or banker in it, to use. Nothing else chooses: the web walker asks
 * this for its bank trips and bank stops, and [api.bot.action.BotBankingActionHandler] for everything else.
 *
 * A bot chooses the way a player would:
 * - **Which bank.** The nearest, as the web walker finds it, swayed by the bot's [BankTaste]: a few seconds for the banks it
 *   likes, more for the banks of the places it knows (see [io.luna.game.model.mob.bot.memory.BotPlacesMemory]), and a good
 *   way more for a loyal bot's favourite.
 * - **Which booth.** Its own spot, a little different from trip to trip, and the one it used last if it can.
 * - **Busy booths.** A booth that someone is standing at, as far as the bot can see, or that another bot is on its way to,
 *   is passed over for a free one. The bot looks again when it gets there, and moves to a free booth if its own was taken.
 *   Bots that don't mind company (see [BankTaste.sharesBooths]) go to their spot anyway and stay there.
 *
 * What the bot likes only sways which bank it goes to, in ticks (see [api.bot.webwalk.plan.WebWalkPlanner.planToNearest]);
 * the web walker still finds the way there, and a trip is never counted as longer than it is.
 *
 * Must be used on the game thread, apart from [claim], [release], [used] and [opened].
 *
 * @author TheLining
 */
object BankChoice {

    /**
     * How much, in ticks, a bot's taste for a booth can sway it: enough that a few tiles inside a bank don't decide.
     */
    private const val BOOTH_TICKS = 6.0

    /**
     * How much sooner, in ticks, a bot goes to a bank of the places it knows best.
     */
    private const val FAMILIAR_TICKS = 4.0

    /**
     * How much sooner, in ticks, a bot goes back to the booth it used last in a bank.
     */
    private const val HABIT_TICKS = 2.0

    /**
     * How much, in ticks, a bot's choice of booth varies from trip to trip.
     */
    private const val MOOD_TICKS = 2.0

    /**
     * How long, in game ticks, a bot's mood for booths lasts: a minute. A trip asked for again within it is the same trip,
     * so the web walker can share its plan.
     */
    private const val MOOD_PERIOD = 100L

    /**
     * How much later, in ticks, a bot goes to a booth for each player that it can see standing at it.
     */
    private const val OCCUPIED_TICKS = 12.0

    /**
     * How much later, in ticks, a bot goes to a booth that another bot is on its way to.
     */
    private const val CLAIMED_TICKS = 8.0

    /**
     * How long, in game ticks, a bot's claim on a booth lasts if it never gets there: a minute.
     */
    private const val CLAIM_TICKS = 100L

    /**
     * The bots on their way to each booth, keyed by its stand, with the tick that each claim runs out at, keyed by the hash
     * of each bot's name.
     */
    private val claims = ConcurrentHashMap<Position, ConcurrentHashMap<Long, Long>>()

    /**
     * The stand that each bot has claimed, keyed by the hash of its name.
     */
    private val claimed = ConcurrentHashMap<Long, Position>()

    /**
     * The booth that each bot used last in each building, until it logs out.
     */
    private val habits: MutableMap<Bot, MutableMap<String, String>> = Collections.synchronizedMap(WeakHashMap())

    /**
     * Finds the banks of the web that a bot may use on a trip.
     *
     * @param bot The bot.
     * @param scope Which banks the trip may use.
     * @return The banks, or none if the web isn't there yet.
     */
    fun candidates(bot: Bot, scope: BankScope): List<BankDefinition> =
        WebWalker.banks().filter { scope.includes(it) && it.questBank?.passes(bot) != false }

    /**
     * Finds how much later, in ticks, a bot would go to each of some banks than to the one it likes best, which is `0`.
     *
     * @param bot The bot.
     * @param banks The banks it may go to.
     * @return The ticks, keyed by the stand of each bank.
     */
    fun preferences(bot: Bot, banks: List<BankDefinition>): Map<Position, Double> {
        if (banks.isEmpty()) {
            return emptyMap()
        }
        val taste = BankTaste.of(bot)
        val known = familiarity(bot)
        val last = synchronized(habits) { habits[bot]?.toMap() }.orEmpty()
        val period = bot.world.currentTick / MOOD_PERIOD
        val ticks = HashMap<Position, Double>(banks.size * 2)
        for (bank in banks) {
            val building = BankBuildings.of(bank)
            var cost = taste.bankTicks * taste.building(building)
            cost += FAMILIAR_TICKS * (1.0 - (building.zones.maxOfOrNull { known[it] ?: 0.0 } ?: 0.0))
            cost += BOOTH_TICKS * taste.booth(bank) + MOOD_TICKS * taste.mood(bank, period)
            if (last[building.id] != null && last[building.id] != bank.id) {
                cost += HABIT_TICKS
            }
            cost += busyTicks(bot, taste, bank.stand)
            ticks.merge(bank.stand, cost, ::minOf)
        }
        val least = ticks.values.min()
        return ticks.mapValues { it.value - least }
    }

    /**
     * Finds the bank that a bot is already at, if its stand is free or the bot doesn't mind company.
     *
     * @param bot The bot.
     * @param banks The banks it may use.
     * @param radius How close to a stand, in tiles on the same plane, is close enough.
     */
    fun standingAt(bot: Bot, banks: List<BankDefinition>, radius: Int = 0): BankDefinition? {
        val shares = BankTaste.of(bot).sharesBooths
        return banks.firstOrNull {
            it.stand.z == bot.position.z && it.stand.computeLongestDistance(bot.position) <= radius &&
                (shares || occupants(bot, it.stand) == 0)
        }
    }

    /**
     * Looks again at a bank once the bot is there. If someone else is standing at its booth, it takes the free booth of the
     * same building that it likes best, nearer ones first, passing over those that others are on their way to. A bot
     * that doesn't mind company stays.
     *
     * @param bot The bot, at or near the stand of [bank].
     * @param bank The bank it went to.
     * @return The bank to use, which is [bank] unless it was taken and another is free.
     */
    fun onArrival(bot: Bot, bank: BankDefinition): BankDefinition {
        val taste = BankTaste.of(bot)
        if (taste.sharesBooths || occupants(bot, bank.stand) == 0) {
            return bank
        }
        val free = BankBuildings.of(bank).banks
            .filter { it.stand != bank.stand && it.questBank?.passes(bot) != false && occupants(bot, it.stand) == 0 }
        val better = (free.filter { coming(bot, it.stand) == 0 }.ifEmpty { free })
            .minByOrNull { BOOTH_TICKS * taste.booth(it) + walkTicks(bot.position, it.stand) } ?: return bank
        bot.log("Bank choice: ${bank.id} is taken, moving to ${better.id}.")
        return better
    }

    /**
     * Claims the bank that a bot likes best before its trip is planned, so that bots choosing at the same moment see it.
     * The claim moves to the bank the trip ends at once it is planned.
     *
     * @param bot The bot.
     * @param banks The banks it may go to.
     * @param preferences What it thinks of them, from [preferences].
     */
    fun intend(bot: Bot, banks: List<BankDefinition>, preferences: Map<Position, Double>) {
        val stand = preferences.minByOrNull { it.value }?.key ?: return
        banks.firstOrNull { it.stand == stand }?.let { claim(bot, it) }
    }

    /**
     * Chooses a booth of the home bank for a bot that is at home.
     *
     * @return The booth, or `null` if the web isn't there yet.
     */
    fun home(bot: Bot): BankDefinition? {
        val home = candidates(bot, BankScope.Home)
        val ticks = preferences(bot, home)
        return home.minByOrNull { (ticks[it.stand] ?: 0.0) + walkTicks(bot.position, it.stand) }
            ?.also { log(bot, it, ticks, BankScope.Home) }
    }

    /**
     * Orders banks that aren't in the web, such as the bankers of a zone that the web can't reach, the way [preferences]
     * would: the bot's own spot and free booths first, then the nearest.
     *
     * @param bot The bot.
     * @param banks The booths and bankers.
     * @return The banks, the one to try first first.
     */
    fun order(bot: Bot, banks: Collection<Entity>): List<Entity> {
        val taste = BankTaste.of(bot)
        val random = Random()
        return banks.sortedBy {
            BOOTH_TICKS * taste.spot(it.position) + MOOD_TICKS * random.nextDouble() +
                busyTicks(bot, taste, it.position) + walkTicks(bot.position, it.position)
        }
    }

    /**
     * Says that a bot is on its way to a bank, so that others choose another booth if they can. A bot has one claim at a
     * time, which runs out after [CLAIM_TICKS].
     */
    fun claim(bot: Bot, bank: BankDefinition) {
        release(bot)
        claims.computeIfAbsent(bank.stand) { ConcurrentHashMap() }[bot.usernameHash] = bot.world.currentTick + CLAIM_TICKS
        claimed[bot.usernameHash] = bank.stand
    }

    /**
     * Drops a bot's claim, if it has one.
     */
    fun release(bot: Bot) {
        val stand = claimed.remove(bot.usernameHash) ?: return
        claims.computeIfPresent(stand) { _, bots -> bots.remove(bot.usernameHash); bots.ifEmpty { null } }
    }

    /**
     * Says that a bot used a bank, which it then goes back to first, and drops its claim.
     */
    fun used(bot: Bot, bank: BankDefinition) {
        release(bot)
        synchronized(habits) { habits.getOrPut(bot) { HashMap() }[BankBuildings.of(bank).id] = bank.id }
    }

    /**
     * Says that a bot opened a booth or banker, which it then goes back to first if it is in the web, and drops its claim.
     */
    fun opened(bot: Bot, bank: Entity) {
        val at = (bank as? Npc)?.basePosition ?: bank.position
        val opened = WebWalker.banks().firstOrNull { it.booth == at }
        if (opened != null) used(bot, opened) else release(bot)
    }

    /**
     * Logs the bank that a bot chose, for the soak's tally of booths.
     */
    fun log(bot: Bot, bank: BankDefinition, preferences: Map<Position, Double>?, scope: BankScope) {
        val taste = BankTaste.of(bot)
        val extra = preferences?.get(bank.stand)?.let { ", extra=%.1ft".format(it) }.orEmpty()
        bot.log("Bank choice: building=${BankBuildings.of(bank).id}, booth=${bank.id}, loyal=${taste.loyal}, " +
                    "shares=${taste.sharesBooths}$extra, scope=$scope")
    }

    /**
     * How well a bot knows the banks of each zone, from `0.0` up to `1.0`, from the places it has worked at that bank
     * there.
     */
    private fun familiarity(bot: Bot): Map<Zone, Double> {
        val known = HashMap<Zone, Double>()
        val places = bot.memory.places
        for (zone in SubZone.entries) {
            val preference = places.preference(zone.name)
            if (preference <= 1.0) {
                continue
            }
            known.merge(zone.bankZone(bot), (preference - 1.0).coerceAtMost(1.0), ::maxOf)
        }
        return known
    }

    /**
     * How much later, in ticks, a bot goes to a booth because others are at it or on their way to it, unless it doesn't
     * mind company.
     */
    private fun busyTicks(bot: Bot, taste: BankTaste, stand: Position): Double {
        if (taste.sharesBooths) {
            return 0.0
        }
        val seen = if (stand.isWithinDistance(bot.position, Position.VIEWING_DISTANCE)) occupants(bot, stand) else 0
        return OCCUPIED_TICKS * seen + CLAIMED_TICKS * coming(bot, stand)
    }

    /**
     * The number of other bots on their way to a stand.
     */
    private fun coming(bot: Bot, stand: Position): Int {
        val now = bot.world.currentTick
        return claims[stand]?.count { (name, until) -> name != bot.usernameHash && until > now } ?: 0
    }

    /**
     * The number of other players standing on a stand.
     */
    private fun occupants(bot: Bot, stand: Position): Int =
        bot.world.locator.findPlayers(stand, 0) { it !== bot && it.position == stand }.size

    /**
     * About how long a running bot takes to get from one place in sight to another, in ticks.
     */
    private fun walkTicks(from: Position, to: Position): Double =
        if (from.z != to.z) Double.MAX_VALUE / 4 else from.computeLongestDistance(to) / 2.0
}
