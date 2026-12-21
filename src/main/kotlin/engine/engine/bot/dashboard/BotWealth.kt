package engine.bot.dashboard

import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot

/**
 * What everything a bot owns is worth, for the fleet of the bot dashboard.
 *
 * Pricing a full bank takes hundreds of lookups, so each bot is priced again only after [LEAST_TICKS] to twice as many
 * ticks. How long depends on its name, so that the bots are not all priced on the same tick. Game thread only.
 *
 * @param world The world whose economy sets the prices, which is not changed.
 * @author cbartram
 */
internal class BotWealth(private val world: World) {

    companion object {

        /**
         * How many ticks a price of a bot's items lasts at least, which is half a minute.
         */
        const val LEAST_TICKS = 50
    }

    /**
     * What a bot was worth, and the tick from which on that is out of date.
     */
    private class Priced(val wealth: Long, val expires: Long)

    private val priced = HashMap<String, Priced>()

    /**
     * Finds out what [bot] is worth, coins included.
     */
    fun of(bot: Bot): Long {
        val now = world.currentTick
        priced[bot.username]?.let { if (now < it.expires) return it.wealth }
        val wealth = bot.itemTracker.entrySet().sumOf { world.economy.peekPrice(it.element) * it.count }
        val lasts = LEAST_TICKS + Math.floorMod(bot.username.hashCode(), LEAST_TICKS)
        priced[bot.username] = Priced(wealth, now + lasts)
        return wealth
    }

    /**
     * Forgets the bots whose price is out of date, which are those that nobody asked about since.
     */
    fun prune() {
        priced.values.removeIf { it.expires <= world.currentTick }
    }
}
