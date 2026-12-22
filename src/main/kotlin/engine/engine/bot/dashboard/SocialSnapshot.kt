package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import java.time.Instant

/**
 * Who knows whom, as the memories of all bots tell it. Immutable, so any thread may read it.
 *
 * As JSON, where a property that is `null` is left out:
 * ```
 * {"time": 1797612479645, "bots": 1349,
 *  "people": [{"name": "brad_nomad", "personality": "NO_LIFE", "combatLevel": 3, "online": true,
 *              "circle": 0}, {"name": "bob"}],
 *  "ties": [{"from": 0, "to": 1, "grudge": 0.25, "liking": 0.0, "last": "KILLED_ME"}]}
 * ```
 *
 * @property bots How many bots there are, also those that nobody knows.
 * @property people Everybody with at least one tie.
 * @property ties The feelings, each in one direction.
 * @author cbartram
 */
data class SocialSnapshot(val time: Instant,
                          val bots: Int,
                          val people: List<AcquaintanceSnapshot>,
                          val ties: List<TieSnapshot>) {
    companion object {
        fun of(bots: List<IndexedBot>, time: Instant): SocialSnapshot {
            val byName = bots.associateBy { it.username }
            val places = LinkedHashMap<String, Int>()
            val ties = ImmutableList.copyOf(bots.flatMap { bot ->
                bot.ties.map { tie ->
                    TieSnapshot(places.getOrPut(bot.username) { places.size },
                        places.getOrPut(tie.name) { places.size }, tie.grudge, tie.liking, tie.last)
                }
            })
            val circles = SocialCircles.of(bots)
            val people = ImmutableList.copyOf(places.keys.map { name ->
                val bot = byName[name]
                AcquaintanceSnapshot(name, bot?.personality, bot?.combatLevel, bot?.online, circles[name])
            })
            return SocialSnapshot(time, bots.size, people, ties)
        }
    }
}

/**
 * Somebody in a [SocialSnapshot]. Only the [name] of a real player is known, or of a bot that has no save.
 *
 * @property circle The number of their circle of friends, from 0 for the largest, or `null` if they are in none.
 * @author cbartram
 */
data class AcquaintanceSnapshot(val name: String,
                                val personality: String?,
                                val combatLevel: Int?,
                                val online: Boolean?,
                                val circle: Int? = null)

/**
 * How one of the people feels about another.
 *
 * @property from Who feels it, as a place in [SocialSnapshot.people].
 * @property to Whom it is about, as a place in the same list.
 * @author cbartram
 */
data class TieSnapshot(val from: Int, val to: Int, val grudge: Double, val liking: Double, val last: String?)
