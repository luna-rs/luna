package api.bot.social

import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import kotlin.random.Random

/**
 * Bots telling somebody they like who killed, scammed or lured them.
 *
 * A warning is an ordinary conversation that players nearby can read. The listener only believes it once every line was
 * said. Bots only tell what happened to themselves, so a story travels one step and never spreads through the world by
 * itself. Real players get known the same way.
 *
 * @author cbartram
 */
internal object BotWarnings {

    /**
     * How often a conversation with somebody who should know is about that.
     */
    private const val CHANCE = 0.25

    /**
     * The least liking for somebody that makes a bot warn them.
     */
    private const val CLOSE_ENOUGH = BotPeopleMemory.FRIENDSHIP / 2

    private val KILLED = listOf(
        listOf("watch out for <name> in the wild", "why what happened", "got pked by <name> last time",
               "ok thanks ill keep an eye out"),
        listOf("u know <name>?", "no why", "killed me and took my stuff", "ouch, ill stay away then"),
        listOf("<name> got me in the wild", "rly? that sucks", "yeah just run if u see that name", "will do ty"))

    private val SCAMMED = listOf(
        listOf("dont trade with <name>", "why not", "got scammed by <name>", "wow ok thanks for telling me"),
        listOf("careful, <name> is a scammer", "serious?", "yeah i lost my stuff", "ok not trading that one"))

    private val LURED = listOf(
        listOf("dont follow <name> anywhere", "why whats up", "its a lure, i died for my items",
               "thats low, thanks for the warning"),
        listOf("if <name> asks u to come along say no", "how come", "got lured and lost everything", "ok good to know"))

    /**
     * Something [teller] can say about [offender].
     */
    class Warning(private val offender: String, private val grudge: Double, val lines: List<String>) {

        /**
         * Makes [listener] wary of the offender, as far as it trusts [teller].
         */
        fun heard(teller: Bot, listener: Bot) {
            if (listener.memory.people.hear(teller.username, offender, grudge)) {
                listener.log("Was warned about $offender by ${teller.username}.")
                // Nobody stays friends with a person they are now wary of.
                listener.world.getPlayer(offender).ifPresent { BotFriendships.review(listener, it) }
            }
        }
    }

    /**
     * Finds something that [teller] should tell [listener] now, or `null` if they talk about something else.
     */
    fun pick(teller: Bot, listener: Bot, random: Random = Random.Default): Warning? {
        val people = teller.memory.people
        val heard = listener.memory.people
        if (people.liking(listener.username) < CLOSE_ENOUGH || heard.liking(teller.username) < CLOSE_ENOUGH ||
            random.nextDouble() >= CHANCE) return null
        val worst = people.worstOffender() ?: return null
        // Whoever has a grudge already knows.
        if (worst.name == listener.username || heard.grudge(worst.name) > 0.0) return null
        val exchanges = when (worst.last) {
            Event.SCAMMED_ME -> SCAMMED
            Event.LURED_ME -> LURED
            else -> KILLED
        }
        val name = worst.name.replace('_', ' ')
        return Warning(worst.name, worst.grudge, exchanges.random(random).map { it.replace("<name>", name) })
    }
}
