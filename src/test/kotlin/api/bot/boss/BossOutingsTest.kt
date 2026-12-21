package api.bot.boss

import api.bot.script.InventoryProductionFixtures
import api.bot.zone.SubZone
import io.luna.game.model.EntityState
import io.luna.game.model.Locatable
import io.luna.game.model.mob.attr.AttributeMap
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Checks how boss parties take recruits from anywhere and how long they wait for them.
 *
 * @author cbartram
 */
class BossOutingsTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    private var now = 1_000_000L
    private val bank = SubZone.FALADOR_EAST_BANK

    @BeforeEach
    fun setUp() {
        BossOutings.clock = { now }
    }

    @AfterEach
    fun tearDown() {
        BossOutings.clear()
        BossOutings.clock = System::currentTimeMillis
    }

    private fun bot(name: String, confidence: Double = 0.8): Bot {
        val bot = mock(Bot::class.java, RETURNS_DEEP_STUBS)
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.isAlive).thenReturn(true)
        `when`(bot.state).thenReturn(EntityState.ACTIVE)
        `when`(bot.username).thenReturn(name)
        `when`(bot.attributes()).thenReturn(AttributeMap())
        `when`(bot.personality.confidence).thenReturn(confidence)
        `when`(bot.preferences.dislikesPlayer(org.mockito.ArgumentMatchers.anyString())).thenReturn(false)
        `when`(bot.position).thenReturn(bank.inside)
        `when`(bot.isWithinDistance(any(Locatable::class.java), anyInt())).thenReturn(true)
        return bot
    }

    @Test
    fun aNewPartyIsListedAsRecruitingUntilItsLeaseEnds() {
        val host = bot("host")
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        assertEquals(listOf(session), BossOutings.recruiting())
        assertEquals(now + BossOutings.RECRUITMENT_MILLIS, session.deadline)

        now += BossOutings.RECRUITMENT_MILLIS
        assertTrue(BossOutings.recruiting().isEmpty())
        assertNull(BossOutings.member(host))
    }

    @Test
    fun aRecruitFromAnywhereJoinsAndBuysTheLateComersTime() {
        val host = bot("host", confidence = 0.5)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        now += 6 * 60_000L
        val recruit = bot("far away")
        val member = BossOutings.join(recruit, session)
        assertNotNull(member)
        assertSame(session, member!!.session)
        assertEquals(now + BossOutings.JOIN_GRACE_MILLIS, session.deadline)
        // The host wants two companions, so the party still recruits.
        assertEquals(listOf(session), BossOutings.recruiting())
    }

    @Test
    fun joinsNeverStretchTheLeasePastItsLimit() {
        val host = bot("host", confidence = 0.1)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        val opened = session.opened
        now += 7 * 60_000L
        BossOutings.join(bot("first"), session)
        now += 7 * 60_000L
        BossOutings.join(bot("second"), session)
        assertEquals(opened + BossOutings.MAX_RECRUITMENT_MILLIS, session.deadline)

        now = opened + BossOutings.MAX_RECRUITMENT_MILLIS
        assertTrue(BossOutings.recruiting().isEmpty())
    }

    @Test
    fun aFullPartyTakesNoMoreRecruitsAndIsNotListed() {
        val host = bot("host", confidence = 0.9)
        val session = BossOutings.joinOrCreate(host, BossTarget.KBD, SubZone.EDGEVILLE_MAIN)!!.session
        assertNotNull(BossOutings.join(bot("companion", confidence = 0.9), session))
        assertTrue(BossOutings.recruiting().isEmpty())
        // Still gathering at the bank, so no second party for the same boss should start.
        assertEquals(listOf(session), BossOutings.recruiting(withRoom = false))
        assertNull(BossOutings.join(bot("late"), session))
    }

    @Test
    fun aBotThatDislikesTheHostOrIsInAnotherPartyStaysOut() {
        val host = bot("host", confidence = 0.1)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        val grudge = bot("grudge")
        `when`(grudge.preferences.dislikesPlayer("host")).thenReturn(true)
        assertNull(BossOutings.join(grudge, session))

        val busy = bot("busy")
        val other = BossOutings.joinOrCreate(busy, BossTarget.KBD, SubZone.EDGEVILLE_MAIN)!!.session
        assertNull(BossOutings.join(busy, session))
        assertSame(other, BossOutings.member(busy)!!.session)
    }

    @Test
    fun aRecruitThatGivesUpFreesItsPlace() {
        val host = bot("host", confidence = 0.9)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        val recruit = bot("recruit")
        val member = BossOutings.join(recruit, session)!!
        assertTrue(BossOutings.recruiting().isEmpty())

        BossOutings.cancel(member)
        assertEquals(listOf(session), BossOutings.recruiting())
        assertNotNull(BossOutings.join(bot("replacement"), session))
    }

    @Test
    fun reachingTheMeetingBankBuysTheOthersSomeTime() {
        val host = bot("host", confidence = 0.1)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        now += 7 * 60_000L
        BossOutings.markPrepared(host)
        assertEquals(now + BossOutings.ARRIVAL_GRACE_MILLIS, session.deadline)
        // Only the first arrival of a member counts.
        now += 60_000L
        BossOutings.markPrepared(host)
        assertEquals(now - 60_000L + BossOutings.ARRIVAL_GRACE_MILLIS, session.deadline)
    }

    @Test
    fun canJoinAnswersWithoutJoining() {
        val host = bot("host", confidence = 0.9)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        val recruit = bot("recruit")
        assertTrue(BossOutings.canJoin(recruit, session))
        assertNull(BossOutings.member(recruit))
        assertFalse(BossOutings.canJoin(host, session))
    }

    @Test
    fun aCautiousRecruitMakesThePartyWaitForMore() {
        val host = bot("host", confidence = 0.9)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        assertNotNull(BossOutings.join(bot("cautious", confidence = 0.1), session))
        assertEquals(3, session.requiredCompanions)
        assertEquals(listOf(session), BossOutings.recruiting())
    }

    @Test
    fun aPartyThatSetsOffIsNoLongerRecruiting() {
        val host = bot("host", confidence = 0.9)
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        val companion = bot("companion", confidence = 0.9)
        BossOutings.join(companion, session)
        BossOutings.markPrepared(host)
        BossOutings.markPrepared(companion)
        assertEquals(BossOutings.Phase.TRAVELLING, session.phase)
        assertTrue(BossOutings.recruiting().isEmpty())
        assertFalse(BossOutings.canJoin(bot("late"), session))
    }
}
