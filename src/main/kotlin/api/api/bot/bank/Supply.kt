package api.bot.bank

import api.bot.action.BotActionHandler
import api.bot.script.ZonedBotScript
import api.predef.itemName
import game.player.item.consume.food.Food as Foods
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import java.util.concurrent.ConcurrentHashMap

/**
 * One thing a bot carries for its work.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @property what What it is, for the log.
 * @property least The least the bot works with. Under it the supply is short, and a trip may be made for it.
 * @property fill How much a bank trip tops it up to, never under [least].
 * @property required Whether the work can't go on without it: a trip that can't get it runs [whenNone]. An optional
 * supply is topped up when the bank has some and otherwise left, as players take food when they have it. The kit is asked
 * for afresh each time, so this can follow the bot's state, as food is required once the bot is hurt.
 * @property mode Who withdraws it, and whether the bot keeps it at the bank.
 * @property whenNone What the bot does when the bank can't help. A script that overrides
 * [ZonedBotScript.onBankCantHelp] without calling the parent skips it.
 */
sealed class Supply(val what: String,
                    val least: Int,
                    fill: Int,
                    val required: Boolean,
                    val mode: Mode,
                    val whenNone: WhenNone) {

    val fill: Int = maxOf(fill, least)

    /**
     * Whether each trip tops it up at the bank ([BankInventory.fetch]).
     */
    val filled: Boolean get() = mode == Mode.MANAGED

    /**
     * Whether the bot keeps it at the bank, up to [fill], instead of depositing it with the rest.
     */
    val kept: Boolean get() = mode != Mode.ASKED

    /**
     * Who withdraws a supply, and whether the bot keeps it at the bank.
     */
    enum class Mode {

        /**
         * Each trip tops it up to [fill] ([BankInventory.fetch]), and the bot keeps it at the bank.
         */
        MANAGED,

        /**
         * The script withdraws it itself, and the bot keeps it at the bank up to [fill]. The supply decides whether a
         * trip is worth making.
         */
        CARRIED,

        /**
         * The script withdraws it itself, and it is deposited with the rest. The supply only decides whether a trip is
         * worth making.
         */
        ASKED
    }

    /**
     * What a bot does when the bank can't give it a supply.
     */
    sealed interface WhenNone {

        /**
         * Ends the script, as when there is no other way to get it.
         */
        data object Stop : WhenNone

        /**
         * Ends the script and gets food next the way the bot's kind does, then comes back to the activity (see
         * [api.bot.action.food.BotFood.ranOut]).
         */
        data object GetFood : WhenNone

        /**
         * Ends the script and has the bot want to own [amount] of the supply's first item, so that it gets some
         * elsewhere before it comes back to this work. A bot that already wants as many or more keeps its want
         * ([Supply.want]).
         */
        data class Want(val amount: Int) : WhenNone

        /**
         * For a supply the script asks for where the bot works ([ZonedBotScript.bankFor]), where ending the script
         * would leave the bot standing there. A trip for it that is called off there becomes a retreat
         * ([ZonedBotScript.retreatToBank]): the bot walks to the bank all the same. At the bank, or before its first
         * trip, it ends the script, and has the bot want [want] of the supply's first item if [want] is set, unless it
         * already wants as many or more ([Supply.want]).
         */
        data class Retreat(val want: Int? = null) : WhenNone

        /**
         * Runs [block] instead, such as buying it somewhere. The trip is already called off when it runs, so it must
         * stop the script, pause it for another, or get the item: otherwise the script asks for the same trip again.
         */
        class Do(val block: suspend () -> Unit) : WhenNone
    }

    /**
     * The item ids that count as this supply.
     */
    abstract val ids: Set<Int>

    /**
     * @return How much of it the bot carries, worn or in its inventory.
     */
    abstract fun carried(bot: Bot): Int

    /**
     * @return How much of it the bot's bank holds.
     */
    abstract fun banked(bot: Bot): Int

    /**
     * Withdraws it from the open bank, up to [fill] or as much as fits.
     *
     * @param allowed Whether the script may still go on.
     */
    protected abstract suspend fun withdraw(bot: Bot, handler: BotActionHandler, wanted: Int, allowed: () -> Boolean)

    /**
     * @return Whether the bot carries less than [least].
     */
    fun isShort(bot: Bot): Boolean = carried(bot) < least

    /**
     * Has the bot want to own [amount] of the supply's first item, unless it already wants as many or more. A fallback
     * never lowers a want the bot has, such as an item's default target, which is what bots buy and trade toward.
     */
    fun want(bot: Bot, amount: Int) {
        val id = ids.first()
        val wanted = bot.preferences.getWantedItem(id)
        if (wanted == null || wanted.target < amount) bot.preferences.addWantedItem(id, amount)
    }

    /**
     * @return Whether a bank trip can bring the bot up to [least]: the bank holds some, and with what the bot carries,
     * enough for one use. A bank with too few for a use helps no more than an empty one.
     */
    fun bankCovers(bot: Bot): Boolean {
        val banked = banked(bot)
        return banked > 0 && carried(bot) + banked >= least
    }

    /**
     * Tops it up to [fill] from the open bank.
     *
     * @return Whether the bot now carries at least [least].
     */
    suspend fun fetch(bot: Bot, handler: BotActionHandler, allowed: () -> Boolean): Boolean {
        val wanted = fill - carried(bot)
        if (wanted > 0 && banked(bot) > 0 && allowed()) withdraw(bot, handler, wanted, allowed)
        return !isShort(bot)
    }

    override fun equals(other: Any?): Boolean = other is Supply && other.javaClass == javaClass && other.ids == ids
    override fun hashCode(): Int = ids.hashCode()

    /**
     * Food that heals at least [minimumHeal], counted in pieces.
     */
    class Food(fill: Int = 1,
               private val minimumHeal: Int = 0,
               least: Int = 1,
               required: Boolean = true,
               whenNone: WhenNone = WhenNone.GetFood) :
        Supply("food", least, fill, required, Mode.MANAGED, whenNone) {

        companion object {

            /**
             * The food ids for each minimum heal asked for so far. The food table never changes, and kits are built
             * often.
             */
            private val IDS = ConcurrentHashMap<Int, Set<Int>>()

            /**
             * @return [share] of the space food can take: the free slots and the food already carried, which the bot
             * keeps at the bank.
             */
            fun spaceShare(bot: Bot, share: Double): Int {
                val food = bot.inventory.sumOf { if (it != null && it.id in Foods.ID_TO_FOOD) it.amount else 0 }
                return ((bot.inventory.computeRemainingSize() + food) * share).toInt()
            }

            /**
             * Withdraws up to [amount] pieces of the foods [ids] from the open bank, in the bank's order: unnoted,
             * never more than fits, and counting what arrived, so a click that fails is made up from the next food.
             *
             * @param allowed Whether the script may still go on.
             * @return How many pieces arrived.
             */
            suspend fun withdraw(bot: Bot, handler: BotActionHandler, ids: Set<Int>, amount: Int,
                                 allowed: () -> Boolean = { true }): Int {
                var remaining = amount
                val foodIds = bot.bank.mapNotNull { it?.id?.takeIf(ids::contains) }
                for (id in foodIds) {
                    if (remaining <= 0 || !allowed()) break
                    val take = minOf(remaining, bot.inventory.computeRemainingSize(), bot.bank.computeAmountForId(id))
                    if (take <= 0) continue
                    val before = bot.inventory.computeAmountForId(id)
                    handler.banking.withdrawUnnoted(Item(id, take), allowed)
                    remaining -= bot.inventory.computeAmountForId(id) - before
                }
                return amount - remaining
            }
        }

        override val ids: Set<Int> = IDS.computeIfAbsent(minimumHeal) { heal ->
            Foods.ID_TO_FOOD.filterValues { it.heal >= heal }.keys
        }

        override fun carried(bot: Bot) = bot.inventory.sumOf { if (it != null && it.id in ids) it.amount else 0 }

        override fun banked(bot: Bot) = bot.bank.sumOf { if (it != null && it.id in ids) it.amount else 0 }

        override suspend fun withdraw(bot: Bot, handler: BotActionHandler, wanted: Int, allowed: () -> Boolean) {
            Food.withdraw(bot, handler, ids, wanted, allowed)
        }
    }

    /**
     * An item, any of [ids] counting, as the forms of a tool do.
     *
     * @property worn Whether one the bot wears counts. Off for a tool it must carry in its inventory, as when the gear
     * it wears may change.
     */
    class Items(override val ids: Set<Int>,
                fill: Int = 1,
                least: Int = 1,
                required: Boolean = true,
                mode: Mode = Mode.MANAGED,
                whenNone: WhenNone = WhenNone.Stop,
                val worn: Boolean = true) :
        Supply(itemName(ids.first()), least, fill, required, mode, whenNone) {

        override fun carried(bot: Bot) = ids.sumOf {
            bot.inventory.computeAmountForId(it) + if (worn) bot.equipment.computeAmountForId(it) else 0
        }

        override fun banked(bot: Bot) = ids.sumOf { bot.bank.computeAmountForId(it) }

        override suspend fun withdraw(bot: Bot, handler: BotActionHandler, wanted: Int, allowed: () -> Boolean) {
            var left = wanted
            for (id in ids) {
                if (left <= 0 || !allowed()) return
                val stackable = Item(id).itemDef.isStackable
                val room = if (stackable) left else minOf(left, bot.inventory.computeRemainingSize())
                val amount = minOf(room, bot.bank.computeAmountForId(id))
                if (amount <= 0) continue
                val before = carried(bot)
                handler.banking.withdrawUnnoted(Item(id, amount), allowed)
                left -= carried(bot) - before
            }
        }
    }
}
