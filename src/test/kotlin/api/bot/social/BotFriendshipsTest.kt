package api.bot.social

import api.bot.script.InventoryProductionFixtures
import engine.bot.speech.BotFriendMessages
import io.luna.game.event.impl.PrivacyListChangeEvent.AddFriendEvent
import io.luna.game.event.impl.PrivacyListChangeEvent.RemoveFriendEvent
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import io.luna.util.StringUtils
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.Optional
import java.util.function.LongSupplier
import java.util.function.Supplier
import kotlin.random.Random

/**
 * Tests how friendships between bots, and with real players, begin and end, and how bots warn each other.
 *
 * @author cbartram
 */
class BotFriendshipsTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    /**
     * Answers with the lowest roll, so that everything that depends on a chance happens.
     */
    private val always = object : Random() {
        override fun nextBits(bitCount: Int) = 0
    }

    private fun <T : Player> name(player: T, name: String): T {
        val friends = HashSet<Long>()
        `when`(player.username).thenReturn(name)
        `when`(player.usernameHash).thenReturn(StringUtils.encodeToBase37(name))
        `when`(player.friends).thenReturn(friends)
        `when`(player.state).thenReturn(EntityState.ACTIVE)
        `when`(player.isAlive).thenReturn(true)
        `when`(player.plugins.post(any())).thenAnswer {
            when (val event = it.arguments[0]) {
                is AddFriendEvent -> friends += event.name
                is RemoveFriendEvent -> friends -= event.name
            }
            null
        }
        return player
    }

    private fun bot(name: String): Bot {
        val bot = name(mock(Bot::class.java, RETURNS_DEEP_STUBS), name)
        val memory = BotMemory(LongSupplier { 1_000_000L }, LongSupplier { 1_000_000L },
                               Supplier { BotPersonality.DEFAULT })
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.memory).thenReturn(memory)
        `when`(bot.world.getPlayer(any<String>())).thenReturn(Optional.empty())
        return bot
    }

    private fun like(bot: Bot, other: Player) = repeat(3) { bot.memory.people.remember(other.username, Event.TEAMED) }

    @Test fun friendshipNeedsBothSides() {
        val amy = bot("amy")
        val bob = bot("bob")
        like(amy, bob)
        BotFriendships.review(amy, bob)
        assertFalse(BotFriendships.areFriends(amy, bob))

        like(bob, amy)
        BotFriendships.review(amy, bob)
        assertTrue(BotFriendships.areFriends(amy, bob) && BotFriendships.areFriends(bob, amy))
    }

    @Test fun killingAFriendEndsItForBoth() {
        val amy = bot("amy")
        val bob = bot("bob")
        repeat(3) { BotFriendships.teamed(amy, bob) }
        assertTrue(BotFriendships.areFriends(amy, bob))

        amy.memory.people.remember("bob", Event.KILLED_ME)
        BotFriendships.review(amy, bob)
        assertEquals(emptySet<Long>(), amy.friends + bob.friends)
    }

    @Test fun realPlayerIsAFriendOnceTheyAddTheBot() {
        val amy = bot("amy")
        val player = name(mock(Player::class.java, RETURNS_DEEP_STUBS), "christian")
        like(amy, player)
        BotFriendships.review(amy, player)
        assertFalse(BotFriendships.areFriends(amy, player))

        player.friends += amy.usernameHash
        BotFriendships.review(amy, player)
        assertTrue(BotFriendships.areFriends(amy, player))
    }

    @Test fun eventBotsMakeNoFriends() {
        val amy = bot("amy")
        val guest = bot("guest")
        `when`(guest.isEventBot).thenReturn(true)
        repeat(3) { BotFriendships.teamed(amy, guest) }
        assertEquals(0, amy.memory.people.size() + guest.memory.people.size())
    }

    @Test fun largeTeamIsRememberedInPart() {
        val team = List(12) { bot("bot$it") }
        BotFriendships.teamed(team)
        assertEquals(setOf(4), team.map { it.memory.people.size() }.toSet())
        val pair = List(2) { bot("pair$it") }
        BotFriendships.teamed(pair)
        assertEquals(0.08, pair[0].memory.people.liking("pair1"), 0.001)
        BotFriendships.teamed(listOf(bot("alone")))
        BotFriendships.teamed(emptyList())
    }

    @Test fun loginForgetsThoseWhoAreNoLongerLiked() {
        val amy = bot("amy")
        val bob = bot("bob")
        like(amy, bob)
        amy.friends += listOf(bob.usernameHash, StringUtils.encodeToBase37("stranger"))
        BotFriendships.prune(amy)
        assertEquals(setOf(bob.usernameHash), amy.friends)
    }

    @Test fun friendsAreWarnedOnlyOfWhatHappenedToTheTeller() {
        val amy = bot("amy")
        val bob = bot("bob")
        val cat = bot("cat")
        amy.memory.people.remember("bad_guy", Event.SCAMMED_ME)
        assertNull(BotWarnings.pick(amy, bob, always))

        like(amy, bob)
        like(bob, amy)
        val warning = BotWarnings.pick(amy, bob, always)
        assertNotNull(warning)
        assertTrue(warning!!.lines.size % 2 == 0 && warning.lines.any { "bad guy" in it })
        assertTrue(warning.lines.all { it.length <= 80 && '<' !in it })
        assertFalse(bob.memory.people.holdsGrudge("bad_guy"))
        warning.heard(amy, bob)
        assertTrue(bob.memory.people.holdsGrudge("bad_guy"))
        assertNull(BotWarnings.pick(amy, bob, always))

        like(bob, cat)
        like(cat, bob)
        assertNull(BotWarnings.pick(bob, cat, always))
    }

    @Test fun onlyMutualFriendsWriteToAPlayer() {
        val amy = bot("amy")
        val player = name(mock(Player::class.java, RETURNS_DEEP_STUBS), "christian")
        `when`(player.privacyOptions).thenReturn(PlayerPrivacy())
        `when`(player.world.getPlayer(amy.usernameHash)).thenReturn(Optional.of(amy))
        `when`(amy.combat.target).thenReturn(null)
        player.friends += amy.usernameHash
        val messages = BotFriendMessages()
        assertEquals(emptyList<Bot>(), messages.friendsOf(player))

        like(amy, player)
        BotFriendships.review(amy, player)
        assertEquals(listOf(amy), messages.friendsOf(player))
    }
}
