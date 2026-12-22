package engine.bot.dashboard

import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import java.util.TreeMap

/**
 * How many feelings there are between the people of the world.
 *
 * @property ties Every feeling, each in one direction.
 * @property grudges Those that are more grudge than liking.
 * @property friendships The pairs of bots who like each other enough to be friends.
 * @author cbartram
 */
data class SocialCounts(val ties: Int, val grudges: Int, val friendships: Int) {
    companion object {
        val NONE = SocialCounts(0, 0, 0)

        fun of(bots: List<IndexedBot>) = SocialCounts(bots.sumOf { it.ties.size },
            bots.sumOf { bot -> bot.ties.count { it.grudge > it.liking } },
            SocialCircles.friendships(bots).size)
    }
}

/**
 * Finds the circles of friends that have formed among the bots. Nobody assigns them: they are the parts of the world
 * where people have more friendships with each other than with others.
 *
 * @author cbartram
 */
internal object SocialCircles {

    /**
     * The fewest friends that are a circle.
     */
    const val LEAST_MEMBERS = 3

    private const val MOST_ROUNDS = 30

    /**
     * Finds every pair of bots who like each other enough and bear no grudge, each once.
     */
    fun friendships(bots: List<IndexedBot>): List<Pair<String, String>> {
        val liked = HashSet<Pair<String, String>>()
        for (bot in bots) {
            for (tie in bot.ties) {
                if (tie.liking >= BotPeopleMemory.FRIENDSHIP && tie.grudge < BotPeopleMemory.GRUDGE_HELD) {
                    liked += bot.username to tie.name
                }
            }
        }
        return liked.filter { (one, other) -> one < other && (other to one) in liked }
    }

    /**
     * Sorts the bots into circles. Everybody goes along with most of their friends until nobody changes any more, and a
     * friend counts for more with every friend they have in common, so that one friendship between two circles does not
     * join them. The same friendships always give the same circles.
     *
     * @return The number of the circle of each member, from 0 for the largest. Whoever is in none is missing.
     */
    fun of(bots: List<IndexedBot>): Map<String, Int> {
        val friends = TreeMap<String, MutableSet<String>>()
        for ((one, other) in friendships(bots)) {
            friends.getOrPut(one) { HashSet() } += other
            friends.getOrPut(other) { HashSet() } += one
        }
        val weights = friends.mapValues { (_, others) ->
            others.associateWith { other -> 1 + friends.getValue(other).count { it in others } }
        }
        val leaders = friends.keys.associateWithTo(HashMap()) { it }
        for (round in 1..MOST_ROUNDS) {
            var changed = false
            for (name in friends.keys) {
                val votes = HashMap<String, Int>()
                weights.getValue(name).forEach { (other, weight) -> votes.merge(leaders.getValue(other), weight, Int::plus) }
                val most = votes.values.max()
                val current = leaders.getValue(name)
                if (votes[current] == most) continue
                leaders[name] = votes.filterValues { it == most }.keys.min()
                changed = true
            }
            if (!changed) break
        }
        return friends.keys.groupBy { leaders.getValue(it) }.values.filter { it.size >= LEAST_MEMBERS }
            .sortedWith(compareByDescending<List<String>> { it.size }.thenBy { it.first() })
            .flatMapIndexed { circle, members -> members.map { it to circle } }.toMap()
    }
}
