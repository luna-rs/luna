package api.bot.bank

import api.bot.action.BotActionHandler
import api.bot.bank.Supply.Mode
import api.bot.bank.Supply.WhenNone
import api.predef.itemName
import io.luna.game.model.Entity
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * One visit to the bank, for a script that banks by hand rather than with a [TripKit]: a quest's items, a minigame's
 * supplies, an outfit.
 *
 * The script says what the bot carries when it leaves, as an [Order]: one rule per item, and the food. [fetch] walks to
 * the bank, puts away and takes out what the rules say, and closes the bank:
 * ```
 * BankFetch.fetch(bot, allowed = ::live) { take(ROPE); more(COINS, 50) }
 * ```
 * Nothing the bot carries is put away unless a rule says so. A withdrawal that doesn't fit fails the visit
 * ([Result.NoRoom]) unless the order says what may make room ([Order.makeRoom], [Order.bankRest]).
 *
 * [store], [depositAll] and [makeRoom] are the usual orders, by name. [visit] is the visit alone, for a script with a
 * step of its own at the open bank. [atOpenBank] is an order at a bank that a trip has open already.
 *
 * Which items, how many and what the script keeps are the script's to say. Which food counts and how it is taken is
 * [BankFood]'s.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @author TheLining
 */
object BankFetch {

    /**
     * How a visit ended.
     */
    sealed interface Result {

        /**
         * The bot carries what the order asked for, and none of what it was to put away.
         */
        object Fetched : Result

        /**
         * The bank didn't hold enough of [missing], which the bot still lacks.
         */
        data class NotBanked(val missing: List<Item>) : Result

        /**
         * The bot couldn't get to a bank or open it.
         */
        object NoBank : Result

        /**
         * The bank didn't hold the food asked for.
         */
        object NoFood : Result

        /**
         * The order didn't fit: the bot had too little room and nothing it may put away for it, or couldn't put away
         * what the order said to.
         */
        object NoRoom : Result

        /**
         * The script stopped allowing the visit.
         */
        object Interrupted : Result

        val fetched: Boolean get() = this == Fetched
    }

    /**
     * Which bank the bot goes to.
     */
    sealed interface Route {

        /**
         * The nearest bank, without a recovery teleport.
         *
         * @property attempts How many times the walk tries.
         * @property native Whether only the bank's own window will do (see
         * [api.bot.action.BotBankingActionHandler.openNative]), as for a quest's bank.
         */
        data class Nearest(val attempts: Int = 2, val native: Boolean = false) : Route

        /**
         * The nearest bank, or the home bank if none can be reached
         * ([api.bot.action.BotBankingActionHandler.travelToBankOpen]).
         */
        object OrHome : Route

        /**
         * A bank the script picks: [reach] takes the bot there and returns the booth or banker, or `null` if it
         * couldn't.
         *
         * @property local Whether the bank is clicked where it stands, without walking to it first.
         */
        class At(val local: Boolean = false, val reach: suspend () -> Entity?) : Route
    }

    /**
     * What a visit may do with the items an order has no rule for.
     */
    internal enum class Room {

        /**
         * They stay where they are.
         */
        NONE,

        /**
         * Whole kinds of them are put away, as many as the order needs room for.
         */
        MAKE,

        /**
         * All of them are put away.
         */
        EMPTY
    }

    /**
     * The food an order takes after its items, through [BankFood].
     */
    internal sealed interface Rations {

        data class Pieces(val pieces: Int, val minimumHeal: Int, val orAny: Boolean, val least: Int, val leave: Int,
                          val only: Set<Int>?) : Rations

        data class Healing(val budget: BankFood.Budget) : Rations
    }

    /**
     * What the bot carries when it leaves the bank. Each call is a rule for one item:
     *
     * | Rule | Taken from the bank | Put away |
     * |---|---|---|
     * | [take] | up to the amount | never |
     * | [more] | that many more | never |
     * | [exactly] | up to the amount | what the bot carries past it |
     * | [notes] | up to the amount, as notes | notes past it, and all its unnoted ones |
     * | [putAway] | nothing | all of it |
     * | [keep] | nothing | never |
     * | [upTo] | nothing | what the bot carries past it, when room is needed |
     *
     * An item with no rule stays where it is. [makeRoom] lets the visit put such items away, as many as the order needs
     * room for, and [bankRest] has it put them all away.
     *
     * A bank that holds too few of an item gives what it has, and the visit fails ([Result.NotBanked]) unless the bot
     * then carries the least the rule asked for, which is the whole amount unless the rule says less.
     *
     * At the bank the visit puts away first, then takes the items in the order they were asked for, then the food.
     * It puts away and takes out as a trip does for its kit ([BankInventory], [Supply.fetch]).
     */
    class Order internal constructor(private val bot: Bot) {

        private val wanted = LinkedHashMap<Int, Int>()
        private val leasts = HashMap<Int, Int>()
        private val exact = HashSet<Int>()
        private val noteIds = HashMap<Int, Int>()
        private val kept = HashSet<Int>()
        private val limits = LinkedHashMap<Int, Int>()
        private val away = LinkedHashSet<Int>()
        private val awayWorn = HashSet<Int>()
        private val slotsOff = HashSet<Int>()

        internal var rations: Rations? = null
            private set

        internal var room = Room.NONE
            private set

        /**
         * Inventory slots left free once the items are taken, for the food or what the script picks up next.
         */
        var spare = 0

        /**
         * The bot carries [amount] of [id]: what it carries counts, and only the rest is taken. An item asked for
         * twice adds up.
         *
         * @param least How many the bot must carry for the visit not to fail ([Result.NotBanked]): all of them, unless
         * the script can work with fewer. A bank that holds too few gives what it has either way.
         */
        fun take(id: Int, amount: Int = 1, least: Int = amount) {
            wanted.merge(id, amount, Int::plus)
            leasts.merge(id, least, Int::plus)
        }

        /**
         * [take] for an item and its amount.
         */
        fun take(item: Item) = take(item.id, item.amount)

        /**
         * [take] for each of [items].
         */
        fun take(items: Iterable<Item>) = items.forEach { take(it) }

        /**
         * The bot carries [amount] more of [id] than it does now.
         *
         * @param least How many more it must come to carry for the visit not to fail, as for [take]: with 1, it takes
         * what the bank has of them.
         */
        fun more(id: Int, amount: Int = 1, least: Int = amount) {
            val carried = if (id in wanted) 0 else bot.inventory.computeAmountForId(id)
            take(id, amount + carried, least + carried)
        }

        /**
         * The bot carries [amount] of [id], no more: what it carries past it is put away.
         */
        fun exactly(id: Int, amount: Int) {
            take(id, amount)
            exact += id
        }

        /**
         * The bot carries [amount] of [id] as notes and none of it unnoted. An item without a note is carried as it
         * is ([exactly]).
         */
        fun notes(id: Int, amount: Int) {
            exactly(id, amount)
            noteId(id).takeIf { it != -1 }?.let { noteIds[id] = it }
        }

        /**
         * All the bot carries of [ids] is put away, such as the notes of an item asked for unnoted. An item that is
         * also asked for stays.
         *
         * @param worn Whether pieces the bot wears are taken off and put away too.
         */
        fun putAway(ids: Iterable<Int>, worn: Boolean = false) {
            away += ids
            if (worn) awayWorn += ids
        }

        /**
         * [putAway] for the ids given.
         */
        fun putAway(vararg ids: Int) = putAway(ids.asIterable())

        /**
         * [ids] are never put away by [makeRoom] or [bankRest]. Items asked for are kept without it.
         */
        fun keep(ids: Iterable<Int>) {
            kept += ids
        }

        /**
         * [keep] for the ids given.
         */
        fun keep(vararg ids: Int) = keep(ids.asIterable())

        /**
         * [id] is kept like [keep], but only [amount] of it: what the bot carries past it may be put away when the
         * order needs room, after everything [makeRoom] may put away.
         */
        fun upTo(id: Int, amount: Int) {
            limits[id] = amount
        }

        /**
         * What the bot wears in the equipment [slots] is taken off, and put away unless it is kept or asked for.
         */
        fun takeOff(slots: Iterable<Int>) {
            slotsOff += slots
        }

        /**
         * [takeOff] for everything the bot wears.
         */
        fun takeOffAll() = takeOff(0 until bot.equipment.capacity())

        /**
         * After the items, [pieces] more pieces of food, each healing at least [minimumHeal] ([BankFood.take]): as many
         * as fit while [leave] slots stay free. The visit fails if fewer than [least] arrive of those that fit.
         *
         * @param orAny Whether any food will do when the bank holds none that heals that much.
         * @param only The foods that count, if only some do, such as the strongest one ([BankFood.strongest]).
         */
        fun food(pieces: Int, minimumHeal: Int = 0, orAny: Boolean = true, least: Int = 1, leave: Int = 0,
                 only: Set<Int>? = null) {
            rations = Rations.Pieces(pieces, minimumHeal, orAny, least, leave, only)
        }

        /**
         * After the items, enough food to carry [budget]'s healing ([BankFood.takeHealing]).
         */
        fun healing(budget: BankFood.Budget) {
            rations = Rations.Healing(budget)
        }

        /**
         * Items with no rule may be put away, whole kinds at a time in inventory order, until the items asked for and
         * the [spare] slots fit.
         */
        fun makeRoom() {
            room = Room.MAKE
        }

        /**
         * Items with no rule are all put away before anything is taken. The bot always goes to the bank.
         */
        fun bankRest() {
            room = Room.EMPTY
        }

        /**
         * @return The id the bot carries [id] as: its note's for [notes], else its own.
         */
        internal fun form(id: Int): Int = noteIds[id] ?: id

        internal fun carried(id: Int): Int = bot.inventory.computeAmountForId(form(id))

        internal fun amount(id: Int): Int = wanted.getValue(id)

        /**
         * @return The items asked for, in the order they were asked for.
         */
        internal fun asked(): List<Int> = wanted.keys.toList()

        /**
         * @return The item [id] as the bot takes it from the bank: a [Supply], as a kit's items are, topped up to the
         * amount asked for and short under its least. What the bot wears doesn't count.
         */
        internal fun line(id: Int): Supply {
            val note = noteIds[id]
            return if (note != null) Notes(id, note, amount(id), leasts.getValue(id))
            else Supply.Items(setOf(id), fill = amount(id), least = leasts.getValue(id), worn = false)
        }

        /**
         * @return What the bot still lacks of the items it carries too few of for the visit not to fail.
         */
        internal fun missing(): List<Item> = wanted.keys.mapNotNull { id ->
            line(id).takeIf { it.isShort(bot) }?.let { Item(id, it.fill - it.carried(bot)) }
        }

        /**
         * @return What the bot lacks of the amounts asked for that its bank holds some of.
         */
        internal fun banked(): List<Item> = wanted.keys.mapNotNull { id ->
            val line = line(id)
            (line.fill - line.carried(bot)).takeIf { it > 0 && line.banked(bot) > 0 }?.let { Item(id, it) }
        }

        /**
         * @return The ids that making room never puts away.
         */
        internal fun held(): Set<Int> = kept + wanted.keys + limits.keys + noteIds.values

        /**
         * @return The carried ids that are put away whole: [putAway]'s, and the unnoted form of [notes]'.
         */
        internal fun carriedAway(): List<Int> =
            (away.filter { it !in wanted } + noteIds.keys).filter { bot.inventory.computeAmountForId(it) > 0 }

        /**
         * @return The equipment slots to take off.
         */
        internal fun wornOff(): List<Int> = bot.equipment.withIndex()
            .filter { (slot, item) -> item != null && (slot in slotsOff || item.id in awayWorn) }.map { it.index }

        /**
         * @return Whether [id], just taken off, is put away.
         */
        internal fun banksWorn(id: Int): Boolean = id in awayWorn || id !in held()

        /**
         * @return The [exactly] and [notes] ids the bot carries too many of.
         */
        internal fun pastExact(): List<Int> = exact.filter { carried(it) > amount(it) }

        /**
         * @return How many of each [upTo] id the bot keeps, never under the amount asked for.
         */
        internal fun limits(): Map<Int, Int> = limits.mapValues { (id, cap) -> maxOf(cap, wanted[id] ?: 0) }

        /**
         * @return The inventory slots the items still to take need.
         */
        internal fun slots(): Int = BankFetch.slots(bot, banked(), noteIds)

        private fun wantsFood(): Boolean = when (val food = rations) {
            null -> false
            is Rations.Pieces -> true
            is Rations.Healing -> BankFood.carriedHealing(bot, food.budget) < food.budget.requiredHealing
        }

        /**
         * @return How the order ends without a visit, when the bank can change nothing for it: the bot lacks nothing
         * its bank holds, wants no food, has nothing to put away and has the [spare] slots free. Otherwise `null`.
         */
        internal fun settled(): Result? {
            if (room == Room.EMPTY || banked().isNotEmpty() || wantsFood() || carriedAway().isNotEmpty() ||
                wornOff().isNotEmpty() || pastExact().isNotEmpty() ||
                bot.inventory.computeRemainingSize() < spare) return null
            val left = missing()
            return if (left.isEmpty()) Result.Fetched else Result.NotBanked(left)
        }
    }

    /**
     * The bot at the open bank of a [visit].
     */
    class Visit internal constructor(val bot: Bot, private val allowed: () -> Boolean) {

        /**
         * Carries out an order at this bank: [BankFetch.fetch] without the walk.
         */
        suspend fun fetch(order: Order.() -> Unit): Result = fill(bot, Order(bot).apply(order), allowed)

        /**
         * Puts away everything the bot carries but [keep].
         */
        suspend fun depositAll(keep: Set<Int> = emptySet()): Result = fetch { keep(keep); bankRest() }
    }

    /**
     * Carries out an [order] in one visit to the bank. A bot the bank can change nothing for doesn't go
     * ([Order.settled]).
     *
     * @param route Which bank to go to.
     * @param restoreNoteMode Whether the bank's withdraw-as-note setting is put back as it was after the visit.
     * @param allowed Whether the script may still go on, checked before each step and click.
     * @param order What the bot carries when it leaves.
     */
    suspend fun fetch(bot: Bot, route: Route = Route.Nearest(), restoreNoteMode: Boolean = false,
                      allowed: () -> Boolean = { true }, order: Order.() -> Unit): Result {
        if (!allowed()) return Result.Interrupted
        val built = Order(bot).apply(order)
        built.settled()?.let { return it }
        return visit(bot, route, restoreNoteMode, allowed) { fill(bot, built, allowed) }
    }

    /**
     * Carries out an [order] at the bank the bot has open, and leaves the bank open: for a step of a [BankTrip] that
     * takes all of something or none of it, which a kit's supplies can't say.
     */
    suspend fun atOpenBank(bot: Bot, allowed: () -> Boolean = { true }, order: Order.() -> Unit): Result {
        if (!allowed()) return Result.Interrupted
        if (!bot.bank.isOpen) return Result.NoBank
        return fill(bot, Order(bot).apply(order)) { bot.bank.isOpen && allowed() }
    }

    /**
     * Puts away in one visit every piece of [ids] the bot carries, and with [worn], wears: what it may not take into a
     * place, or on a trip. A bot that has none of them doesn't go.
     *
     * @return [Result.Fetched] once the bot has none of them, or [Result.NoRoom] if one couldn't be put away.
     */
    suspend fun store(bot: Bot, ids: Collection<Int>, worn: Boolean = true, route: Route = Route.Nearest(),
                      allowed: () -> Boolean = { true }): Result =
        fetch(bot, route, allowed = allowed) { putAway(ids, worn) }

    /**
     * Puts away everything the bot carries but [keep], at the nearest bank or else the home bank.
     *
     * @param worn Whether everything the bot wears is taken off and put away too.
     */
    suspend fun depositAll(bot: Bot, keep: Set<Int> = emptySet(), worn: Boolean = false, route: Route = Route.OrHome,
                           allowed: () -> Boolean = { true }): Result =
        fetch(bot, route, allowed = allowed) {
            keep(keep)
            if (worn) takeOffAll()
            bankRest()
        }

    /**
     * Frees [slots] inventory slots by putting away whole kinds of items, never [keep]. A bot with the slots free
     * doesn't go.
     */
    suspend fun makeRoom(bot: Bot, slots: Int, keep: Set<Int> = emptySet(), route: Route = Route.Nearest(),
                         allowed: () -> Boolean = { true }): Result =
        fetch(bot, route, allowed = allowed) {
            keep(keep)
            spare = slots
            makeRoom()
        }

    /**
     * Gets the bot to an open bank, runs [atBank] there and closes the bank: with a click when [atBank] got to the end,
     * and at once when the script stopped allowing the visit.
     *
     * For a script with a step of its own at the bank, such as an order that follows what an earlier one brought. The
     * clicks in [atBank] are the script's own ([api.bot.action.BotBankingActionHandler]) or an order's ([Visit.fetch]).
     *
     * @return What [atBank] returned, or [Result.NoBank] or [Result.Interrupted] if the bot never got to run it.
     */
    suspend fun visit(bot: Bot, route: Route = Route.Nearest(), restoreNoteMode: Boolean = false,
                      allowed: () -> Boolean = { true }, atBank: suspend Visit.() -> Result): Result {
        if (!allowed()) return Result.Interrupted
        val banking = bot.actionHandler.banking
        val noteMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE) != 0
        try {
            if (!open(bot, route, allowed)) return if (allowed()) Result.NoBank else Result.Interrupted
            if (!allowed()) return Result.Interrupted
            val result = Visit(bot, allowed).atBank()
            if (restoreNoteMode) banking.clickBankingMode(noteMode)
            if (!allowed() || result == Result.Interrupted) return Result.Interrupted
            bot.actionHandler.widgets.clickCloseInterface()
            return if (allowed()) result else Result.Interrupted
        } finally {
            if (restoreNoteMode) banking.clickBankingMode(noteMode)
            if (bot.bank.isOpen) bot.overlays.closeWindows()
        }
    }

    /**
     * @return The inventory slots that [items] take once withdrawn from the bank: a stack the bot already carries takes
     * none, and nothing is counted past what the bank holds. An item taken as notes ([notes]: its id to its note's)
     * takes one slot unless the bot carries the note.
     */
    fun slots(bot: Bot, items: List<Item>, notes: Map<Int, Int> = emptyMap()): Int = items.sumOf {
        val note = notes[it.id]
        when {
            note != null -> if (bot.inventory.computeAmountForId(note) > 0) 0 else 1
            !it.itemDef.isStackable -> minOf(it.amount, bot.bank.computeAmountForId(it.id))
            bot.inventory.computeAmountForId(it.id) > 0 -> 0
            else -> 1
        }
    }

    private suspend fun open(bot: Bot, route: Route, allowed: () -> Boolean): Boolean {
        if (bot.bank.isOpen) return true
        val handler = bot.actionHandler
        return when (route) {
            is Route.Nearest -> {
                val bank = handler.webWalkToNearestBank(attempts = route.attempts, fallback = false) ?: return false
                allowed() && if (route.native) handler.banking.openNative(bank, allowed)
                    else handler.banking.open(bank, allowed = allowed)
            }
            Route.OrHome -> handler.banking.travelToBankOpen()
            is Route.At -> {
                val bank = route.reach() ?: return false
                allowed() && handler.banking.open(bank, local = route.local, allowed = allowed)
            }
        }
    }

    /**
     * Carries out [order] at the open bank.
     */
    private suspend fun fill(bot: Bot, order: Order, allowed: () -> Boolean): Result {
        if (!allowed()) return Result.Interrupted
        val handler = bot.actionHandler
        val banking = handler.banking
        val inventory = BankInventory(bot, handler)
        for (id in order.carriedAway()) {
            if (!allowed()) return Result.Interrupted
            if (!inventory.putAwayAll(id)) return Result.NoRoom
        }
        if (!allowed()) return Result.Interrupted
        val held = order.held()
        if (order.room == Room.EMPTY && !inventory.putAwayAllBut(held)) return Result.NoRoom
        for (slot in order.wornOff()) {
            if (!allowed()) return Result.Interrupted
            val worn = bot.equipment[slot] ?: continue
            if (!bot.inventory.hasSpaceFor(worn) &&
                (order.room != Room.MAKE || !makeRoom(bot, inventory, 1, held, allowed))) return Result.NoRoom
            if (!handler.equipment.unequip(slot)) return Result.NoRoom
            if (order.banksWorn(worn.id) && !inventory.putAwayAll(worn.id)) return Result.NoRoom
        }
        for (id in order.pastExact()) {
            if (!allowed()) return Result.Interrupted
            val surplus = order.carried(id) - order.amount(id)
            if (surplus > 0 && !inventory.putAway(Item(order.form(id), surplus))) return Result.NoRoom
        }
        val needed = order.slots() + order.spare
        val roomMade = order.room == Room.MAKE && makeRoom(bot, inventory, needed, held, allowed) ||
            trim(bot, inventory, needed, order.limits(), allowed)
        if (!allowed()) return Result.Interrupted
        if (!roomMade) return Result.NoRoom

        for (id in order.asked()) {
            if (!allowed()) return Result.Interrupted
            order.line(id).fetch(bot, handler, allowed)
        }
        if (!allowed()) return Result.Interrupted
        val left = order.missing()
        if (left.isNotEmpty()) return Result.NotBanked(left)

        val food = order.rations
        if (food != null) banking.clickBankingMode(false)
        val fed = when (food) {
            null -> true
            is Rations.Pieces -> {
                val fits = minOf(food.pieces, bot.inventory.computeRemainingSize() - food.leave)
                val taken = when {
                    fits <= 0 -> 0
                    food.only != null -> BankFood.take(bot, food.only, fits, allowed)
                    else -> BankFood.take(bot, fits, food.minimumHeal, orAny = food.orAny, allowed = allowed)
                }
                taken >= minOf(food.least, fits)
            }
            is Rations.Healing -> BankFood.takeHealing(bot, food.budget, allowed)
        }
        return if (!allowed()) Result.Interrupted else if (fed) Result.Fetched else Result.NoFood
    }

    private fun noteId(id: Int): Int = ItemDefinition.ALL.get(id).map { it.notedId.orElse(-1) }.orElse(-1)

    /**
     * An item an order takes as notes ([Order.notes]): the bot carries its [note], and its bank holds the item.
     */
    private class Notes(private val id: Int, private val note: Int, amount: Int, least: Int) :
        Supply(itemName(id), least, amount, required = true, Mode.MANAGED, WhenNone.Stop) {

        override val ids: Set<Int> = setOf(note)

        override fun carried(bot: Bot) = bot.inventory.computeAmountForId(note)

        override fun banked(bot: Bot) = bot.bank.computeAmountForId(id)

        override suspend fun withdraw(bot: Bot, handler: BotActionHandler, wanted: Int, allowed: () -> Boolean) {
            if (!allowed()) return
            val banking = handler.banking
            banking.clickBankingMode(true)
            banking.withdraw(Item(id, minOf(wanted, banked(bot))), allowed)
            banking.clickBankingMode(false)
        }
    }

    /**
     * Puts away whole kinds of items not in [held], in inventory order, until [slots] slots are free.
     */
    private suspend fun makeRoom(bot: Bot, inventory: BankInventory, slots: Int, held: Set<Int>,
                                 allowed: () -> Boolean): Boolean {
        while (bot.inventory.computeRemainingSize() < slots) {
            if (!allowed()) return false
            val id = bot.inventory.firstOrNull { it != null && it.id !in held }?.id ?: return false
            val before = bot.inventory.computeAmountForId(id)
            if (!inventory.putAwayAll(id) || bot.inventory.computeAmountForId(id) >= before) return false
        }
        return true
    }

    /**
     * Puts away what the bot carries past [limits], kind by kind, until [slots] slots are free.
     */
    private suspend fun trim(bot: Bot, inventory: BankInventory, slots: Int, limits: Map<Int, Int>,
                             allowed: () -> Boolean): Boolean {
        for ((id, limit) in limits) {
            if (bot.inventory.computeRemainingSize() >= slots) return true
            if (!allowed()) return false
            val surplus = bot.inventory.computeAmountForId(id) - limit
            if (surplus > 0 && !inventory.putAway(Item(id, surplus))) return false
        }
        return bot.inventory.computeRemainingSize() >= slots
    }
}
