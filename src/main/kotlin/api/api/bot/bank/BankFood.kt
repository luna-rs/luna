package api.bot.bank

import api.bot.script.BotScript.ActionSafety
import game.player.Sound
import game.player.item.consume.food.Food
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.bot.Bot
import java.util.concurrent.ConcurrentHashMap

/**
 * The food a bot takes from its bank: which food counts, how much of it the bot carries and its bank holds, and the
 * withdrawal itself. Every bot that banks for food takes it here, whether a kit tops it up ([Supply.Food]) or a script
 * that banks by hand asks for it ([take]).
 *
 * Food is asked for in one of two ways. In pieces: so many pieces, each healing at least so much ([take]). Or by
 * healing: enough to heal so much in all, in bites that each heal at least so much ([Budget], [takeHealing]), which
 * counts a half-eaten pie for the one bite left in it and packs the food that heals most first. How much a piece of
 * work needs is that work's to say. Eating, and getting food when the bank has none, are not banking
 * ([api.bot.action.food.BotFood]).
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @author TheLining
 * @author lare96
 */
object BankFood {

    /**
     * The most inventory slots that food counted by healing takes up.
     */
    const val HEALING_SLOTS = 20

    /**
     * The food ids for each minimum heal asked for so far. The food table never changes, and kits are built often.
     */
    private val IDS = ConcurrentHashMap<Int, Set<Int>>()

    /**
     * @return The foods that heal from [minimumHeal] to [maximumHeal].
     */
    fun ids(minimumHeal: Int = 0, maximumHeal: Int = Int.MAX_VALUE): Set<Int> =
        if (maximumHeal != Int.MAX_VALUE) Food.ID_TO_FOOD.filterValues { it.heal in minimumHeal..maximumHeal }.keys
        else IDS.computeIfAbsent(minimumHeal) { heal -> Food.ID_TO_FOOD.filterValues { it.heal >= heal }.keys }

    /**
     * @return How many pieces of the foods [ids] the bot carries.
     */
    fun carried(bot: Bot, ids: Set<Int>): Int = bot.inventory.sumOf { if (it != null && it.id in ids) it.amount else 0 }

    /**
     * @return How many pieces of the foods [ids] the bot's bank holds.
     */
    fun banked(bot: Bot, ids: Set<Int>): Int = bot.bank.sumOf { if (it != null && it.id in ids) it.amount else 0 }

    /**
     * @return [share] of the space food can take: the free slots and the food already carried, which the bot keeps at
     * the bank.
     */
    fun spaceShare(bot: Bot, share: Double): Int =
        ((bot.inventory.computeRemainingSize() + carried(bot, Food.ID_TO_FOOD.keys)) * share).toInt()

    /**
     * @return Up to [pieces] pieces of the one food in the bot's bank that heals most, to take with [take], or `null`
     * if its bank holds no food.
     */
    fun strongest(bot: Bot, pieces: Int): Item? {
        val id = Food.ID_TO_FOOD.entries.filter { it.value.heal > 0 && bot.bank.computeAmountForId(it.key) > 0 }
            .maxByOrNull { it.value.heal }?.key ?: return null
        return Item(id, minOf(pieces, bot.bank.computeAmountForId(id)))
    }

    /**
     * Takes food from the open bank for a script that banks by hand: up to [pieces] pieces that heal from
     * [minimumHeal] to [maximumHeal].
     *
     * @param orAny Whether any food will do when the bank holds none that heals that much.
     * @return How many pieces arrived.
     */
    suspend fun take(bot: Bot, pieces: Int, minimumHeal: Int = 0, maximumHeal: Int = Int.MAX_VALUE,
                     orAny: Boolean = true, allowed: () -> Boolean = { true }): Int {
        var ids = ids(minimumHeal, maximumHeal)
        val narrowed = minimumHeal != 0 || maximumHeal != Int.MAX_VALUE
        if (orAny && narrowed && bot.bank.none { it != null && it.id in ids }) ids = ids()
        return take(bot, ids, pieces.coerceAtLeast(1), allowed)
    }

    /**
     * Takes up to [pieces] pieces of the foods [ids] from the open bank, in the bank's order: unnoted, never more
     * than fits, and counting what arrived, so a click that fails is made up from the next food. It waits until the
     * bot is left in peace first, since a withdrawal is refused while the bot fights.
     *
     * @param allowed Whether the script may still go on.
     * @return How many pieces arrived.
     */
    suspend fun take(bot: Bot, ids: Set<Int>, pieces: Int, allowed: () -> Boolean = { true }): Int {
        if (!allowed() || !ActionSafety.NON_COMBAT.await(bot) || !allowed()) return 0
        val banking = bot.actionHandler.banking
        var remaining = pieces
        val foodIds = bot.bank.mapNotNull { it?.id?.takeIf(ids::contains) }
        for (id in foodIds) {
            if (remaining <= 0 || !allowed()) break
            val take = minOf(remaining, bot.inventory.computeRemainingSize(), bot.bank.computeAmountForId(id))
            if (take <= 0) continue
            val before = bot.inventory.computeAmountForId(id)
            banking.withdrawUnnoted(Item(id, take), allowed)
            remaining -= bot.inventory.computeAmountForId(id) - before
        }
        return pieces - remaining
    }

    // By healing.

    /**
     * One trip's healing budget and minimum useful bite, independent of item names or ownership location.
     *
     * @property minimumBiteHealing Smallest individual heal accepted for this trip.
     * @property requiredHealing Total remaining healing needed before departure.
     * @author lare96
     */
    data class Budget(val minimumBiteHealing: Int, val requiredHealing: Int)

    /**
     * What is left to eat of one item.
     *
     * @property food The food it is.
     * @property biteHealing What one bite heals.
     * @property remainingBites How many bites are left in it.
     * @property healing What all its bites heal together.
     * @property delay The delay between bites.
     */
    data class Portion(val food: Food, val biteHealing: Int, val remainingBites: Int, val healing: Int, val delay: Int)

    /**
     * @return What is left to eat of the item [id], following the food's own chain of portions, or `null` for what
     * isn't food to count by healing: drinks, notes and empty dishes.
     */
    fun portion(id: Int): Portion? {
        val food = Food.ID_TO_FOOD[id] ?: return null
        if (food.heal <= 0 || food.sound == Sound.LIQUID) return null
        var current: Int? = id
        var bites = 0
        while (current != null && bites < 4) {
            if (Food.ID_TO_FOOD[current] !== food) return null
            bites++
            current = food.getNextId(current)
        }
        if (current != null) return null
        return Portion(food, food.heal, bites, food.heal * bites, food.delay)
    }

    /**
     * @return How many of each food the [containers] hold, counting only what is really there.
     */
    fun stock(vararg containers: ItemContainer): Map<Int, Int> {
        val result = HashMap<Int, Int>()
        for (container in containers) for (item in container) {
            if (item == null || item.amount <= 0 || portion(item.id) == null) continue
            result[item.id] = ((result[item.id] ?: 0).toLong() + item.amount)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return result
    }

    /**
     * Chooses what to take from [stock] to meet [budget]: the food that heals most a piece first, then the stronger
     * bite, then the lower id. It never changes [stock].
     *
     * @param slots The inventory slots the food may take, never more than [HEALING_SLOTS].
     * @return What to take, or `null` when [stock] can't heal that much in those slots.
     */
    fun plan(stock: Map<Int, Int>, budget: Budget, slots: Int = HEALING_SLOTS): List<Item>? {
        val healing = budget.requiredHealing
        if (healing <= 0) return emptyList()
        var remainingSlots = slots.coerceIn(0, HEALING_SLOTS)
        val candidates = suitable(stock, budget.minimumBiteHealing)
        val result = ArrayList<Item>()
        var planned = 0L
        for ((id, available, portion) in candidates) {
            val needed = ((healing.toLong() - planned + portion.healing - 1) / portion.healing)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val count = minOf(available, remainingSlots, needed)
            if (count <= 0) continue
            result += Item(id, count)
            planned += portion.healing.toLong() * count
            remainingSlots -= count
            if (planned >= healing) return result
        }
        return null
    }

    /**
     * @return The most healing [stock] can give in [HEALING_SLOTS] slots with bites of at least [budget]'s minimum.
     */
    fun availableHealing(stock: Map<Int, Int>, budget: Budget): Int {
        var slots = HEALING_SLOTS
        var healing = 0
        for ((_, amount, portion) in suitable(stock, budget.minimumBiteHealing)) {
            val packed = minOf(slots, amount)
            healing += packed * portion.healing
            slots -= packed
            if (slots == 0) break
        }
        return healing
    }

    private fun suitable(stock: Map<Int, Int>, minimumBite: Int) = stock.entries.mapNotNull { (id, amount) ->
        if (amount <= 0) null else portion(id)?.takeIf { it.biteHealing >= minimumBite }?.let { Triple(id, amount, it) }
    }.sortedWith(compareByDescending<Triple<Int, Int, Portion>> { it.third.healing }
        .thenByDescending { it.third.biteHealing }.thenBy { it.first })

    /**
     * @return How much the food the bot carries heals, counting only bites of at least [budget]'s minimum.
     */
    fun carriedHealing(bot: Bot, budget: Budget): Int =
        stock(bot.inventory).entries.sumOf { (id, amount) ->
            val portion = portion(id)!!
            if (portion.biteHealing >= budget.minimumBiteHealing) portion.healing.toLong() * amount else 0L
        }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /**
     * Takes from the open bank the food the bot is missing to carry [budget] ([plan]). A withdrawal that falls short
     * ends it, and the bot keeps what arrived.
     *
     * @return Whether the bot now carries that much healing.
     */
    suspend fun takeHealing(bot: Bot, budget: Budget, allowed: () -> Boolean = { true }): Boolean {
        if (!allowed()) return false
        val carried = carriedHealing(bot, budget)
        if (carried >= budget.requiredHealing) return true
        if (!bot.bank.isOpen) return false
        val carriedSlots = stock(bot.inventory).entries.sumOf { (id, amount) ->
            if (portion(id)!!.biteHealing >= budget.minimumBiteHealing) amount.coerceAtMost(28) else 0
        }
        val freeSlots = minOf(HEALING_SLOTS - carriedSlots, bot.inventory.computeRemainingSize()).coerceAtLeast(0)
        val plan = plan(stock(bot.bank), budget.copy(requiredHealing = budget.requiredHealing - carried), freeSlots)
            ?: return false
        for (item in plan) {
            val before = bot.inventory.computeAmountForId(item.id)
            if (!bot.actionHandler.banking.withdrawUnnoted(item, allowed) ||
                bot.inventory.computeAmountForId(item.id) - before < item.amount) return false
        }
        return carriedHealing(bot, budget) >= budget.requiredHealing
    }
}
