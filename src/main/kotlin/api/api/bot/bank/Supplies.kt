package api.bot.bank

import game.player.item.consume.potion.Potion
import io.luna.game.model.mob.bot.Bot

/**
 * The named pieces a [TripKit] is made of, so a kit reads as what the bot takes along:
 * `TripKit(Supplies.tool(rod), Supplies.item(bait, fill = 250))`.
 *
 * @author TheLining
 */
object Supplies {

    /**
     * Every antipoison dose, strongest potion first and the fewest doses of each first.
     */
    val ANTIPOISONS: List<Int> = listOf(Potion.ANTIDOTE_PLUS_PLUS, Potion.ANTIDOTE_PLUS, Potion.SUPER_ANTIPOISON,
        Potion.ANTIPOISON_POTION).flatMap { it.doses.reversed() }

    /**
     * A tool, any of [ids] counting. The script withdraws it itself, and the bot keeps it at the bank.
     */
    fun tool(ids: Collection<Int>): Supply = Supply.Items(ids.toSet(), filled = false, kept = true)

    /**
     * Food that heals at least [minimumHeal], topped up to [fill] pieces.
     */
    fun food(fill: Int = 1, minimumHeal: Int = 0, required: Boolean = true,
             fallback: Supply.Fallback = Supply.Fallback.GET_FOOD): Supply =
        Supply.Food(fill, minimumHeal, required = required, fallback = fallback)

    /**
     * Food for getting hurt, topped up to [share] of the space food can take (see [Supply.Food.spaceShare]).
     *
     * @param required Whether the bot can't go on without it, as once it is hurt.
     */
    fun spareFood(bot: Bot, share: Double, required: Boolean): Supply =
        Supply.Food(fill = Supply.Food.spaceShare(bot, share), required = required)

    /**
     * One dose of any antipoison ([ANTIPOISONS]).
     */
    fun antipoison(required: Boolean = true, filled: Boolean = true, kept: Boolean = filled,
                   orElse: (suspend () -> Unit)? = null): Supply =
        Supply.Items(ANTIPOISONS.toSet(), required = required, filled = filled, kept = kept, orElse = orElse)

    /**
     * The runes of a spell, enough for one cast at least and topped up to [casts] casts. The script withdraws them
     * itself, and the bot keeps them at the bank.
     *
     * @param costs How many of each rune one cast takes.
     * @param orElse What the bot does when the bank holds none of a rune.
     */
    fun runes(costs: Map<Int, Int>, casts: Int, orElse: (Int) -> (suspend () -> Unit)?): List<Supply> =
        costs.map { (id, amount) ->
            Supply.Items(id, fill = amount * casts, least = amount, required = false, filled = false, kept = true,
                orElse = orElse(id))
        }

    /**
     * Ranged ammunition, topped up to [stock]. The script withdraws it itself, and the bot keeps it at the bank.
     */
    fun ammo(id: Int, stock: Int, orElse: (suspend () -> Unit)?): Supply =
        Supply.Items(id, fill = stock, required = false, filled = false, kept = true, orElse = orElse)

    /**
     * An item, any of [ids] counting.
     */
    fun item(ids: Collection<Int>, fill: Int = 1, least: Int = 1, required: Boolean = true, filled: Boolean = true,
             kept: Boolean = filled, orElse: (suspend () -> Unit)? = null): Supply =
        Supply.Items(ids.toSet(), fill, least, required, Supply.Fallback.STOP, filled, kept, orElse)

    /**
     * An item.
     */
    fun item(id: Int, fill: Int = 1, least: Int = 1, required: Boolean = true, filled: Boolean = true,
             kept: Boolean = filled, orElse: (suspend () -> Unit)? = null): Supply =
        item(setOf(id), fill, least, required, filled, kept, orElse)
}
