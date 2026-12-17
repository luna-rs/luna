package api.bot.bank

import io.luna.game.model.mob.bot.Bot

/**
 * What a bot carries for its work, and so what a bank trip is for.
 *
 * A player knows what they take on a trip and what their bank holds. When something runs out they bank if the bank has
 * more, and otherwise get it somewhere else or stop, without walking to the bank to find out. A bot does the same with a
 * kit: one list of supplies ([Supply]) per script, each saying how much the bot carries of it, how much its bank holds,
 * how to withdraw it and what to do when there is none. [BankTrip] reads the kit to decide whether a trip is worth
 * making ([worthTrip]), [BankInventory] fills it at the bank, and the script runs a supply's [Supply.whenNone] when the
 * bank can't help.
 *
 * Anything in the inventory that isn't part of the kit, other than coins, is something to put away ([carriesDeposit]).
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @property supplies What the bot carries.
 * @property coversRestock Whether the kit is all a bank trip restocks, so that a trip the kit has no use for can be
 * dropped. By default only a kit that fills all its supplies itself; a script that withdraws exactly its kit says so.
 * @author TheLining
 */
class TripKit(val supplies: List<Supply>, val coversRestock: Boolean = supplies.all { it.filled }) {

    constructor(vararg supplies: Supply) : this(supplies.toList())

    /**
     * @return The supplies the bot carries less than the least of, that it can't go on without.
     */
    fun short(bot: Bot): List<Supply> = supplies.filter { it.required && it.isShort(bot) }

    /**
     * @return The kit's own supply of the same kind as [supply] and sharing an item with it, which carries the kit's
     * amounts and limits, or `null` if the kit has none.
     */
    fun own(supply: Supply): Supply? = supplies.firstOrNull { it.javaClass == supply.javaClass && it.ids.any { id -> id in supply.ids } }

    /**
     * @return Whether an item is part of the kit, which the bot carries for its work and doesn't put away.
     */
    fun keeps(id: Int): Boolean = supplies.any { id in it.ids }

    /**
     * @return The kit with [supply] added, as a subclass adds its own supplies to its parent's kit.
     */
    operator fun plus(supply: Supply?): TripKit =
        if (supply == null) this else TripKit(supplies + supply, coversRestock && supply.filled)

    /**
     * @return The kit with [other]'s supplies added after its own, as a script carries a shared kit besides its own.
     */
    operator fun plus(other: TripKit): TripKit = TripKit(supplies + other.supplies, coversRestock && other.coversRestock)

    /**
     * @param keep Items the bot carries for its work besides the kit, such as a zone's entry item.
     * @return Whether the bot carries something it would put in the bank: anything but coins, the kit and [keep].
     */
    fun carriesDeposit(bot: Bot, keep: Set<Int> = emptySet()): Boolean = bot.inventory.any {
        it != null && it.id != COINS && it.id !in keep && !keeps(it.id)
    }

    /**
     * @param wanted What the trip is for.
     * @return Whether a trip for [wanted] gets the bot anything: the bank holds enough of one for a use
     * ([Supply.bankCovers]), or the bot has something to put away.
     */
    fun worthTrip(bot: Bot, wanted: Collection<Supply>, keep: Set<Int> = emptySet()): Boolean =
        wanted.any { it.bankCovers(bot) } || carriesDeposit(bot, keep)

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
 * Adds [supply] to a parent's kit, which may be `null` for a parent that declares none.
 */
operator fun TripKit?.plus(supply: Supply?): TripKit = (this ?: TripKit.EMPTY) + supply

/**
 * Adds [other] to a parent's kit, which may be `null` for a parent that declares none.
 */
operator fun TripKit?.plus(other: TripKit): TripKit = (this ?: TripKit.EMPTY) + other
