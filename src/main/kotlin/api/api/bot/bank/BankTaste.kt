package api.bot.bank

import api.bot.webwalk.model.BankDefinition
import api.bot.webwalk.plan.RouteHabits
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import java.util.SplittableRandom

/**
 * How a bot likes its banks: which buildings it would rather use and which booth in them is its spot. Like
 * [RouteHabits], it only depends on the bot's name and personality, so it is the same after every login and nothing is
 * saved.
 *
 * Some bots are loyal to a bank. They have a favourite among the banks near them and will walk a good way further to use
 * it, the way a player always banks at Varrock East although West is closer.
 *
 * Some bots don't mind company. They go to their own spot even when someone is standing there, the way players crowd
 * one booth in a busy bank.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @property seed The seed of the bot's tastes.
 * @property loyal Whether the bot is loyal to a bank.
 * @property sharesBooths Whether the bot uses a booth that someone else is at.
 * @property bankTicks How much, in ticks, the bot's taste for a building can sway it.
 * @author TheLining
 */
class BankTaste private constructor(private val seed: Long, val loyal: Boolean, val sharesBooths: Boolean,
                                    val bankTicks: Double) {

    companion object {

        /**
         * The share of bots that are loyal to a bank.
         */
        const val LOYAL_SHARE = 0.15

        /**
         * The share of bots that don't mind company at a booth.
         */
        const val SHARING_SHARE = 0.25

        /**
         * How much, in ticks, a loyal bot's taste for a building can sway it: about 24 seconds of running.
         */
        const val LOYAL_TICKS = 40.0

        /**
         * How much, in ticks, the taste of a bot that isn't loyal can sway it, at the lowest intelligence. The most
         * intelligent bots are swayed half as much.
         */
        const val TASTE_TICKS = 6.0

        /**
         * Kept apart from the seeds of the bot's other habits, so that a bot's taste in banks doesn't follow its taste in
         * routes.
         */
        private const val SALT = 0x5bd1e9955bd1e995L

        private const val LOYAL_KEY = 1L

        private const val SHARING_KEY = 2L

        /**
         * Finds the taste of a bot.
         */
        fun of(bot: Bot): BankTaste = of(bot.username, bot.personality.intelligence)

        /**
         * Finds the taste of a bot by its name.
         *
         * @param name The name of the bot.
         * @param intelligence How intelligent it is, from `0.0` to `1.0`.
         */
        fun of(name: String, intelligence: Double): BankTaste {
            val seed = RouteHabits.mix(RouteHabits.mix(name.lowercase().hashCode().toLong() * -0x61c8864680b583ebL) xor SALT)
            val loyal = unit(seed, LOYAL_KEY) < LOYAL_SHARE
            val ticks = if (loyal) LOYAL_TICKS else TASTE_TICKS * (1.0 - 0.5 * intelligence.coerceIn(0.0, 1.0))
            return BankTaste(seed, loyal, unit(seed, SHARING_KEY) < SHARING_SHARE, ticks)
        }

        /**
         * Draws a number from `0.0` up to `1.0` that only depends on a seed and a key.
         */
        private fun unit(seed: Long, key: Long): Double = SplittableRandom(RouteHabits.mix(seed xor RouteHabits.mix(key))).nextDouble()
    }

    /**
     * How much the bot dislikes a building, from `0.0` for its favourite up to `1.0`.
     */
    fun building(building: BankBuilding): Double = unit(seed, building.id.hashCode().toLong() shl 8)

    /**
     * How much the bot dislikes a booth or banker, from `0.0` for its spot up to `1.0`.
     */
    fun booth(bank: BankDefinition): Double = unit(seed, bank.id.hashCode().toLong() shl 24)

    /**
     * How much the bot's mood keeps it from a booth or banker for a while, from `0.0` up to `1.0`.
     *
     * @param bank The booth or banker.
     * @param period The stretch of time that the mood lasts, by number.
     */
    fun mood(bank: BankDefinition, period: Long): Double =
        unit(seed xor RouteHabits.mix(period + 1), bank.id.hashCode().toLong() shl 24)

    /**
     * How much the bot dislikes a booth or banker that isn't in the web, by where it is, from `0.0` up to `1.0`.
     */
    fun spot(position: Position): Double = unit(seed, position.hashCode().toLong() shl 40)
}
