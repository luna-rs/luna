package api.bot.bank

import api.bot.bank.Supply.Mode
import api.bot.bank.Supply.WhenNone
import game.player.item.consume.potion.Potion
import io.luna.game.model.mob.bot.Bot

/**
 * The named pieces a [TripKit] is made of, so a kit reads as what the bot takes along:
 * `TripKit(Supplies.tool(rod), Supplies.item(bait, fill = 250))`.
 *
 * Plain items come three ways, by who withdraws them ([Supply.Mode]): [item] is topped up at each trip, [carried] is
 * withdrawn by the script and kept at the bank, and [asked] is withdrawn by the script and deposited with the rest.
 *
 * How bot banking fits together: see [BankTrip].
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
    fun tool(ids: Collection<Int>): Supply = carried(ids)

    /**
     * Food that heals at least [minimumHeal], topped up to [fill] pieces.
     */
    fun food(fill: Int = 1, minimumHeal: Int = 0, required: Boolean = true,
             whenNone: WhenNone = WhenNone.GetFood): Supply =
        Supply.Food(fill, minimumHeal, required = required, whenNone = whenNone)

    /**
     * Food for getting hurt, topped up to [share] of the space food can take (see [Supply.Food.spaceShare]).
     *
     * @param required Whether the bot can't go on without it, as once it is hurt.
     */
    fun spareFood(bot: Bot, share: Double, required: Boolean): Supply =
        Supply.Food(fill = Supply.Food.spaceShare(bot, share), required = required)

    /**
     * One dose of any antipoison ([ANTIPOISONS]), topped up at each trip.
     */
    fun antipoison(required: Boolean = true): Supply = item(ANTIPOISONS, required = required)

    /**
     * The runes of a spell, enough for one cast at least and topped up to [casts] casts. The script withdraws them
     * itself, and the bot keeps them at the bank.
     *
     * @param costs How many of each rune one cast takes.
     * @param whenNone What the bot does when the bank holds none of a rune.
     */
    fun runes(costs: Map<Int, Int>, casts: Int, whenNone: (Int) -> WhenNone): List<Supply> =
        costs.map { (id, amount) ->
            carried(id, fill = amount * casts, least = amount, required = false, whenNone = whenNone(id))
        }

    /**
     * Ranged ammunition, topped up to [stock]. The script withdraws it itself, and the bot keeps it at the bank.
     */
    fun ammo(id: Int, stock: Int, whenNone: WhenNone): Supply =
        carried(id, fill = stock, required = false, whenNone = whenNone)

    /**
     * An item, any of [ids] counting, topped up to [fill] at each trip.
     *
     * @param worn Whether one the bot wears counts (see [Supply.Items.worn]).
     */
    fun item(ids: Collection<Int>, fill: Int = 1, least: Int = 1, required: Boolean = true,
             whenNone: WhenNone = WhenNone.Stop, worn: Boolean = true): Supply =
        Supply.Items(ids.toSet(), fill, least, required, Mode.MANAGED, whenNone, worn)

    /**
     * An item, topped up to [fill] at each trip.
     *
     * @param worn Whether one the bot wears counts (see [Supply.Items.worn]).
     */
    fun item(id: Int, fill: Int = 1, least: Int = 1, required: Boolean = true,
             whenNone: WhenNone = WhenNone.Stop, worn: Boolean = true): Supply =
        item(setOf(id), fill, least, required, whenNone, worn)

    /**
     * An item, any of [ids] counting, that the script withdraws itself and the bot keeps at the bank up to [fill].
     */
    fun carried(ids: Collection<Int>, fill: Int = 1, least: Int = 1, required: Boolean = true,
                whenNone: WhenNone = WhenNone.Stop): Supply =
        Supply.Items(ids.toSet(), fill, least, required, Mode.CARRIED, whenNone)

    /**
     * An item that the script withdraws itself and the bot keeps at the bank up to [fill].
     */
    fun carried(id: Int, fill: Int = 1, least: Int = 1, required: Boolean = true,
                whenNone: WhenNone = WhenNone.Stop): Supply = carried(setOf(id), fill, least, required, whenNone)

    /**
     * An item, any of [ids] counting, that the script withdraws itself and deposits with the rest. It only decides
     * whether a trip is worth making.
     */
    fun asked(ids: Collection<Int>, fill: Int = 1, least: Int = 1, required: Boolean = true,
              whenNone: WhenNone = WhenNone.Stop): Supply =
        Supply.Items(ids.toSet(), fill, least, required, Mode.ASKED, whenNone)

    /**
     * An item that the script withdraws itself and deposits with the rest. It only decides whether a trip is worth
     * making.
     */
    fun asked(id: Int, fill: Int = 1, least: Int = 1, required: Boolean = true,
              whenNone: WhenNone = WhenNone.Stop): Supply = asked(setOf(id), fill, least, required, whenNone)
}
