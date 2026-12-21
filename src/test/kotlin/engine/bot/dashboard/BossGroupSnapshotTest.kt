package engine.bot.dashboard

import api.bot.boss.BossOutings
import api.bot.boss.BossRecruitment
import api.bot.boss.BossTarget
import api.bot.script.InventoryProductionFixtures
import api.bot.zone.SubZone
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.attr.AttributeMap
import io.luna.game.model.mob.bot.Bot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant
import kotlin.time.Duration.Companion.minutes

/**
 * Tests which bots the dashboard shows as a group that goes for a boss.
 *
 * @author cbartram
 */
class BossGroupSnapshotTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    private var now = 1_000_000L

    private val bank = SubZone.FALADOR_EAST_BANK

    @BeforeEach fun setUp() {
        BossOutings.clock = { now }
    }

    @AfterEach fun tearDown() {
        BossOutings.clear()
        BossOutings.clock = System::currentTimeMillis
    }

    private fun bot(name: String, position: Position = bank.inside, after: BossTarget? = BossTarget.MOLE): Bot {
        val bot = mock(Bot::class.java, RETURNS_DEEP_STUBS)
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.isAlive).thenReturn(true)
        `when`(bot.state).thenReturn(EntityState.ACTIVE)
        `when`(bot.username).thenReturn(name)
        `when`(bot.combatLevel).thenReturn(70)
        `when`(bot.health).thenReturn(40)
        `when`(bot.totalHealth).thenReturn(66)
        `when`(bot.attributes()).thenReturn(AttributeMap())
        `when`(bot.position).thenReturn(position)
        `when`(bot.combat.target).thenReturn(null)
        `when`(bot.preferences.dislikesPlayer(org.mockito.ArgumentMatchers.anyString())).thenReturn(false)
        val scripts = after?.let { listOf(BossRecruitment.script(bot, it, BotGearPurpose.MELEE, 30.minutes, true)) }
        `when`(bot.scriptStack.scripts).thenReturn(scripts ?: emptyList())
        return bot
    }

    @Test fun aGatheringPartyNamesItsHostFirstAndWhatItWaitsFor() {
        val host = bot("zoe")
        val recruit = bot("amy")
        val session = BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)!!.session
        BossOutings.join(recruit, session)
        BossOutings.markPrepared(host)

        val group = BossGroupSnapshot.of(listOf(recruit, bot("nobody", after = null), host)).single()
        assertEquals("Giant Mole" to BossGroupPhase.RECRUITING, group.boss to group.phase)
        assertEquals("FALADOR_EAST_BANK" to 4, group.zone to group.size)
        assertEquals(Instant.ofEpochMilli(session.deadline), group.until)
        assertEquals(listOf("zoe" to true, "amy" to false), group.members.map { it.bot to it.ready })
        assertEquals(listOf(true, false), group.members.map { it.host })
        assertEquals(40 to 66, group.members[0].health to group.members[0].totalHealth)
    }

    @Test fun lookingAtAnOverduePartyDoesNotEndIt() {
        val host = bot("zoe")
        BossOutings.joinOrCreate(host, BossTarget.MOLE, bank)
        now += BossOutings.MAX_RECRUITMENT_MILLIS
        assertEquals(BossGroupPhase.RECRUITING, BossGroupSnapshot.of(listOf(host)).single().phase)
        assertNotNull(BossOutings.peek(host), "The dashboard changed the game.")
        assertNull(BossOutings.member(host))
    }

    @Test fun thoseInTheLairFightTogetherAndTheOthersGetReady() {
        val mole = mock(Npc::class.java, RETURNS_DEEP_STUBS)
        `when`(mole.isAlive).thenReturn(true)
        `when`(mole.isBoss).thenReturn(true)
        `when`(mole.def().name).thenReturn("Giant Mole")
        `when`(mole.health).thenReturn(120)
        `when`(mole.totalHealth).thenReturn(200)
        val lair = Position(1760, 5180)
        val fighters = listOf(bot("bob", lair), bot("amy", lair)).onEach { `when`(it.combat.target).thenReturn(mole) }

        val (fighting, preparing) = BossGroupSnapshot.of(listOf(bot("cat"), bot("dan", after = BossTarget.KBD)) + fighters)
            .partition { it.phase == BossGroupPhase.FIGHTING }
        assertEquals(listOf("amy", "bob"), fighting.single().members.map { it.bot })
        assertEquals(listOf(BossHealthSnapshot("Giant Mole", 120, 200)), fighting.single().targets)
        assertEquals("Giant Mole", fighting.single().members[0].target)
        assertNull(fighting.single().until)
        assertEquals(listOf("cat", "dan"), preparing.flatMap { it.members }.map { it.bot }.sorted())
        assertEquals(2, preparing.size)
        assertTrue(preparing.all { it.phase == BossGroupPhase.PREPARING && it.targets.isEmpty() })
    }
}
