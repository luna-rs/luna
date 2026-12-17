package api.bot.bank

import api.bot.action.BotActionHandler
import api.bot.script.ZonedBotScript
import api.predef.itemName
import game.player.item.consume.food.Food as Foods
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * One thing a bot carries for its work.
 *
 * @property what What it is, for the log.
 * @property least The least the bot works with. Under it the need is short, and a trip may be made for it.
 * @property fill How much a bank trip tops it up to, never under [least].
 * @property required Whether the work can't go on without it: a trip that can't get it runs [fallback]. An optional
 * need is topped up when the bank has some and otherwise left, as players take food when they have it. The kit is asked
 * for afresh each time, so this can follow the bot's state, as food is required once the bot is hurt.
 * @property fallback What the bot does when the bank can't help.
 * @property filled Whether [ZonedBotScript] withdraws it. A script that withdraws a need itself sets this to `false`,
 * and the need then only decides whether a trip is worth making.
 * @property kept Whether the bot keeps it at the bank, up to [fill], instead of depositing it with the rest.
 * @property orElse What the bot does instead of [fallback] when the bank can't help, such as buying it somewhere. The
 * trip is already called off when it runs, so it must stop the script, pause it for another, or get the item: otherwise
 * the script asks for the same trip again. A script that overrides [ZonedBotScript.onBankCantHelp] without calling
 * the parent skips it.
 */
sealed class TripNeed(val what: String,
                      val least: Int,
                      fill: Int,
                      val required: Boolean,
                      val fallback: Fallback,
                      val filled: Boolean,
                      val kept: Boolean,
                      val orElse: (suspend () -> Unit)?) {

    val fill: Int = maxOf(fill, least)

    /**
     * What a bot does when the bank can't give it a need.
     */
    enum class Fallback {

        /**
         * Ends the script, as when there is no other way to get it.
         */
        STOP,

        /**
         * Ends the script and gets food next the way the bot's kind does, then comes back to the activity (see
         * [api.bot.action.food.BotFood.ranOut]).
         */
        GET_FOOD
    }

    /**
     * The item ids that count as this need.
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
     * Tops it up to [fill] from the open bank.
     *
     * @return Whether the bot now carries at least [least].
     */
    suspend fun fetch(bot: Bot, handler: BotActionHandler, allowed: () -> Boolean): Boolean {
        val wanted = fill - carried(bot)
        if (wanted > 0 && banked(bot) > 0 && allowed()) withdraw(bot, handler, wanted, allowed)
        return !isShort(bot)
    }

    override fun equals(other: Any?): Boolean = other is TripNeed && other.javaClass == javaClass && other.ids == ids
    override fun hashCode(): Int = ids.hashCode()

    /**
     * Food that heals at least [minimumHeal], counted in pieces.
     */
    class Food(fill: Int = 1,
               private val minimumHeal: Int = 0,
               least: Int = 1,
               required: Boolean = true,
               filled: Boolean = true,
               kept: Boolean = filled,
               fallback: Fallback = Fallback.GET_FOOD) :
        TripNeed("food", least, fill, required, fallback, filled, kept, null) {

        companion object {

            /**
             * @return [share] of the space food can take: the free slots and the food already carried, which the bot
             * keeps at the bank.
             */
            fun spaceShare(bot: Bot, share: Double): Int {
                val food = Foods.ID_TO_FOOD.keys.sumOf { bot.inventory.computeAmountForId(it) }
                return ((bot.inventory.computeRemainingSize() + food) * share).toInt()
            }
        }

        override val ids: Set<Int> = Foods.ID_TO_FOOD.filterValues { it.heal >= minimumHeal }.keys

        override fun carried(bot: Bot) = ids.sumOf { bot.inventory.computeAmountForId(it) }

        override fun banked(bot: Bot) = ids.sumOf { bot.bank.computeAmountForId(it) }

        override suspend fun withdraw(bot: Bot, handler: BotActionHandler, wanted: Int, allowed: () -> Boolean) {
            var remaining = wanted
            val foodIds = bot.bank.mapNotNull { it?.id?.takeIf(ids::contains) }
            for (id in foodIds) {
                if (remaining <= 0 || !allowed()) return
                val amount = minOf(remaining, bot.inventory.computeRemainingSize(), bot.bank.computeAmountForId(id))
                if (amount <= 0) continue
                val before = bot.inventory.computeAmountForId(id)
                handler.banking.withdrawUnnoted(Item(id, amount), allowed)
                remaining -= bot.inventory.computeAmountForId(id) - before
            }
        }
    }

    /**
     * An item, any of [ids] counting, as the forms of a tool do.
     */
    class Items(override val ids: Set<Int>,
                fill: Int = 1,
                least: Int = 1,
                required: Boolean = true,
                fallback: Fallback = Fallback.STOP,
                filled: Boolean = true,
                kept: Boolean = filled,
                orElse: (suspend () -> Unit)? = null) :
        TripNeed(itemName(ids.first()), least, fill, required, fallback, filled, kept, orElse) {

        constructor(id: Int, fill: Int = 1, least: Int = 1, required: Boolean = true, filled: Boolean = true,
                    kept: Boolean = filled, orElse: (suspend () -> Unit)? = null) :
            this(setOf(id), fill, least, required, Fallback.STOP, filled, kept, orElse)

        override fun carried(bot: Bot) = ids.sumOf { bot.inventory.computeAmountForId(it) + bot.equipment.computeAmountForId(it) }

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
