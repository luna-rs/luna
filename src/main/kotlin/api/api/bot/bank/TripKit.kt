package api.bot.bank

import api.bot.script.ZonedBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * What a bot carries for its work, and so what a bank trip is for.
 *
 * A player knows what they take on a trip and what their bank holds. When something runs out they bank if the bank has
 * more, and otherwise get it somewhere else or stop, without walking to the bank to find out. A bot does the same with a
 * kit: one list of supplies ([Supply]) per script, each saying how much the bot carries of it, how much its bank holds,
 * how to withdraw it and what to do when there is none. [ZonedBotScript] reads the kit to decide whether a trip is worth
 * making ([worthTrip]), fills it at the bank, and runs a need's [Supply.fallback] when the bank can't help.
 *
 * Anything in the inventory that isn't part of the kit, other than coins, is something to put away ([carriesDeposit]).
 *
 * @property needs What the bot carries.
 * @property coversRestock Whether the kit is all a bank trip restocks, so that a trip the kit has no use for can be
 * dropped. By default only a kit that fills all its needs itself; a script that withdraws exactly its kit says so.
 * @author TheLining
 */
class TripKit(val needs: List<Supply>, val coversRestock: Boolean = needs.all { it.filled }) {

    constructor(vararg needs: Supply) : this(needs.toList())

    /**
     * @return The needs the bot carries less than the least of, that it can't go on without.
     */
    fun short(bot: Bot): List<Supply> = needs.filter { it.required && it.isShort(bot) }

    /**
     * @return The kit's own need of the same kind as [need] and sharing an item with it, which carries the kit's
     * amounts and limits, or `null` if the kit has none.
     */
    fun own(need: Supply): Supply? = needs.firstOrNull { it.javaClass == need.javaClass && it.ids.any { id -> id in need.ids } }

    /**
     * @return Whether an item is part of the kit, which the bot carries for its work and doesn't put away.
     */
    fun keeps(id: Int): Boolean = needs.any { id in it.ids }

    /**
     * @return The kit with [need] added, as a subclass adds its own needs to its parent's kit.
     */
    operator fun plus(need: Supply?): TripKit =
        if (need == null) this else TripKit(needs + need, coversRestock && need.filled)

    /**
     * @return The kit with [other]'s needs added after its own, as a script carries a shared kit besides its own.
     */
    operator fun plus(other: TripKit): TripKit = TripKit(needs + other.needs, coversRestock && other.coversRestock)

    /**
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     * @return Whether the bot carries something it would put in the bank: anything but coins, the kit and [keep].
     */
    fun carriesDeposit(bot: Bot, keep: Set<Int> = emptySet()): Boolean = bot.inventory.any {
        it != null && it.id != COINS && it.id !in keep && !keeps(it.id)
    }

    /**
     * @param wanted What the trip is for.
     * @return Whether a trip for [wanted] gets the bot anything: the bank holds some of one, or the bot has something to
     * put away.
     */
    fun worthTrip(bot: Bot, wanted: Collection<Supply>, keep: Set<Int> = emptySet()): Boolean =
        wanted.any { it.banked(bot) > 0 } || carriesDeposit(bot, keep)

    companion object {

        /**
         * Coins aren't a reason to bank: players carry them about.
         */
        private const val COINS = 995

        /**
         * The kit of a script that declares none: everything the bot carries but coins can be put away.
         */
        val EMPTY = TripKit(emptyList())
    }
}

/**
 * Adds [need] to a parent's kit, which may be `null` for a parent that declares none.
 */
operator fun TripKit?.plus(need: Supply?): TripKit = (this ?: TripKit.EMPTY) + need

/**
 * Adds [other] to a parent's kit, which may be `null` for a parent that declares none.
 */
operator fun TripKit?.plus(other: TripKit): TripKit = (this ?: TripKit.EMPTY) + other
