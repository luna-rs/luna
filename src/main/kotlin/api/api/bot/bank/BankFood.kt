package api.bot.bank

import api.bot.script.BotScript.ActionSafety
import game.player.item.consume.food.Food
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import java.util.concurrent.ConcurrentHashMap

/**
 * The food a bot takes from its bank: which food counts, how much of it the bot carries and its bank holds, and the
 * withdrawal itself. Every bot that banks for food takes it here, whether a kit tops it up ([Supply.Food]) or a script
 * that banks by hand asks for it ([take]).
 *
 * Food is asked for in pieces: so many pieces, each healing at least so much. How many pieces a piece of work needs is
 * that work's to say. Eating, and getting food when the bank has none, are not banking
 * ([api.bot.action.food.BotFood]).
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @author TheLining
 */
object BankFood {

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
     * Takes food from the open bank for a script that banks by hand: up to [pieces] pieces that heal from
     * [minimumHeal] to [maximumHeal].
     *
     * @param orAny Whether any food will do when the bank holds none that heals that much.
     * @return How many pieces arrived.
     */
    suspend fun take(bot: Bot, pieces: Int, minimumHeal: Int = 0, maximumHeal: Int = Int.MAX_VALUE,
                     orAny: Boolean = true): Int {
        var ids = ids(minimumHeal, maximumHeal)
        val narrowed = minimumHeal != 0 || maximumHeal != Int.MAX_VALUE
        if (orAny && narrowed && bot.bank.none { it != null && it.id in ids }) ids = ids()
        return take(bot, ids, pieces.coerceAtLeast(1))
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
        if (!ActionSafety.NON_COMBAT.await(bot)) return 0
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
}
