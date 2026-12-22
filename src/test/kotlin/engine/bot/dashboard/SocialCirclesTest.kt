package engine.bot.dashboard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * Tests how circles of friends are found among the feelings of the bots.
 *
 * @author cbartram
 */
class SocialCirclesTest {

    private fun bots(vararg friendships: Pair<String, String>, more: Map<String, List<BotTie>> = emptyMap()): List<IndexedBot> {
        val ties = HashMap<String, List<BotTie>>()
        for ((one, other) in friendships) {
            ties.merge(one, listOf(BotTie(other, 0.0, 0.3, "TALKED")), List<BotTie>::plus)
            ties.merge(other, listOf(BotTie(one, 0.0, 0.3, "TALKED")), List<BotTie>::plus)
        }
        more.forEach { (name, extra) -> ties.merge(name, extra, List<BotTie>::plus) }
        return ties.map { (name, ties) -> IndexedBot(name, "NONE", 3, emptyList(), 0, 0, ties, null) }
    }

    private val twoCircles = arrayOf("a1" to "a2", "a2" to "a3", "a1" to "a3", "a1" to "a4", "a2" to "a4", "a3" to "a4",
        "b1" to "b2", "b2" to "b3", "b1" to "b3", "a1" to "b1", "c1" to "c2")

    @Test fun circlesSplitWhereFriendshipsAreFew() {
        val circles = SocialCircles.of(bots(*twoCircles))
        assertEquals(mapOf(0 to listOf("a1", "a2", "a3", "a4"), 1 to listOf("b1", "b2", "b3")),
            circles.keys.sorted().groupBy { circles.getValue(it) })
        assertEquals(circles, SocialCircles.of(bots(*twoCircles).reversed()))
    }

    @Test fun oneSidedAndSpoiltLikingIsNoFriendship() {
        val bots = bots(more = mapOf(
            "amy" to listOf(BotTie("bob", 0.0, 0.3, null), BotTie("cat", 0.2, 0.3, null)),
            "bob" to listOf(BotTie("amy", 0.0, 0.1, null)),
            "cat" to listOf(BotTie("amy", 0.0, 0.3, null))))
        assertEquals(emptyList<Pair<String, String>>(), SocialCircles.friendships(bots))
        assertEquals(emptyMap<String, Int>(), SocialCircles.of(bots))
    }

    @Test fun countsAndGraphTellAboutThem() {
        val bots = bots(*twoCircles, more = mapOf("a1" to listOf(BotTie("z", 0.3, 0.0, "KILLED_ME"))))
        assertEquals(SocialCounts(23, 1, 11), SocialCounts.of(bots))
        val people = SocialSnapshot.of(bots, Instant.EPOCH).people.associateBy { it.name }
        assertEquals(listOf(0, 1, null, null), listOf("a4", "b2", "c1", "z").map { people.getValue(it).circle })
    }
}
