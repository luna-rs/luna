package engine.bot.dashboard

import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.script.DynamicBotScript
import api.bot.script.InventoryProductionFixtures
import api.bot.script.ZonedBotScript
import api.bot.zone.SubZone
import api.bot.zone.Zone
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.mob.MobList
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.script.BotScriptManager
import io.luna.game.model.mob.bot.script.BotScriptStack
import io.luna.game.task.Task
import io.luna.game.task.TaskManager
import io.luna.util.GsonUtils
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.Logger
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.apache.logging.log4j.core.config.Configurator
import org.apache.logging.log4j.core.config.Property
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import kotlin.time.Duration.Companion.minutes

/**
 * Tests the fleet snapshot the bot dashboard publishes from the game thread.
 *
 * @author cbartram
 */
class BotDashboardSnapshotsTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initialize()
    }

    /**
     * A script that works in one zone.
     *
     * @author cbartram
     */
    private class MarketScript(bot: Bot) :
        ZonedBotScript(bot, 8.minutes, mutableListOf(SubZone.SEERS_VILLAGE_MARKETPLACE)) {
        override suspend fun executeInZone(): Boolean = true
        override fun snapshot(): BotScriptData? = null
    }

    private val online = ArrayList<Player>()
    private val tasks = TaskManager()
    private lateinit var world: World
    private lateinit var snapshots: BotDashboardSnapshots

    @Suppress("UNCHECKED_CAST")
    @BeforeEach fun setup() {
        val players = mock(MobList::class.java) as MobList<Player>
        `when`(players.iterator()).thenAnswer { online.iterator() }
        world = mock(World::class.java)
        `when`(world.players).thenReturn(players)
        `when`(world.currentTick).thenReturn(77L)
        doAnswer { tasks.schedule(it.getArgument(0)) }.`when`(world).schedule(any(Task::class.java))
        snapshots = BotDashboardSnapshots(world, true)
    }

    private fun bot(name: String): Bot {
        val bot = InventoryProductionFixtures.bot()
        val skills = SkillSet(bot)
        val stack = BotScriptStack(bot, mock(BotScriptManager::class.java))
        val memory = BotMemory({ 0L }, { 0L }, { BotPersonality.DEFAULT })
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.username).thenReturn(name)
        `when`(bot.combatLevel).thenReturn(3)
        `when`(bot.skills).thenReturn(skills)
        `when`(bot.personality).thenReturn(BotPersonality.DEFAULT)
        `when`(bot.memory).thenReturn(memory)
        `when`(bot.position).thenReturn(Position(3222, 3219, 1))
        `when`(bot.zone).thenReturn(Zone.LUMBRIDGE)
        `when`(bot.scriptStack).thenReturn(stack)
        return bot
    }

    private fun <T : BotScript> run(bot: Bot, script: T): T = script.also { bot.scriptStack.pushTail(it) }

    private fun workIn(script: ZonedBotScript, zone: SubZone) =
        ZonedBotScript::class.java.getDeclaredField("activeZone").run {
            isAccessible = true
            set(script, zone)
        }

    private fun tick(times: Int) = repeat(times) { tasks.runTaskIteration() }

    @Test fun idleBotIsListedWhereItStands() {
        online += bot("idle")

        snapshots.start()

        val snapshot = snapshots.fleet()
        assertEquals(77L, snapshot.tick)
        assertEquals(listOf(BotFleetRow("idle", 3, 30, BotPersonality.DEFAULT.type.name, null, null, "LUMBRIDGE", null,
            3222, 3219, 1, false)), snapshot.bots)
        assertTrue(snapshot.activities.isEmpty())
        assertTrue(snapshot.scripts.isEmpty())
        assertEquals(mapOf("LUMBRIDGE" to 1), snapshot.zones)
    }

    @Test fun workingBotShowsItsActivityScriptAndWorkingZone() {
        val bot = bot("worker").also { online += it }
        bot.memory.diary.begin("TRADING", Standing(0, 0, 0))
        val script = run(bot, MarketScript(bot))
        snapshots.start()

        val travelling = snapshots.fleet().bots.single()
        assertEquals("TRADING", travelling.activity)
        assertEquals("MarketScript", travelling.script)
        assertEquals("LUMBRIDGE", travelling.zone)
        assertNull(travelling.subZone)

        workIn(script, SubZone.SEERS_VILLAGE_MARKETPLACE)
        tick(BotDashboardSnapshots.FLEET_TICKS)

        val working = snapshots.fleet().bots.single()
        assertEquals("SEERS_VILLAGE", working.zone)
        assertEquals("SEERS_VILLAGE_MARKETPLACE", working.subZone)
    }

    @Test fun anonymousScriptGoesByTheClassThatDeclaresIt() {
        val bot = bot("dynamic").also { online += it }
        run(bot, object : DynamicBotScript(bot) {
            override suspend fun run(): Boolean = true
        })

        snapshots.start()

        assertEquals("BotDashboardSnapshotsTest", snapshots.fleet().bots.single().script)
        assertEquals(mapOf("BotDashboardSnapshotsTest" to 1), snapshots.fleet().scripts)
    }

    @Test fun countsAddUpBotsByActivityZoneAndScript() {
        val bots = listOf("a", "b", "c").map { bot(it) }.onEach { online += it }
        bots.take(2).forEach { workIn(run(it, MarketScript(it)), SubZone.SEERS_VILLAGE_MARKETPLACE) }
        bots[0].memory.diary.begin("TRADING", Standing(0, 0, 0))
        bots[1].memory.diary.begin("TRADING", Standing(0, 0, 0))
        bots[2].memory.diary.begin("SKILLING", Standing(0, 0, 0))

        snapshots.start()

        val snapshot = snapshots.fleet()
        assertEquals(mapOf("TRADING" to 2, "SKILLING" to 1), snapshot.activities)
        assertEquals(mapOf("SEERS_VILLAGE" to 2, "LUMBRIDGE" to 1), snapshot.zones)
        assertEquals(mapOf("MarketScript" to 2), snapshot.scripts)
    }

    @Test fun humansAreListedOnlyWhileTheyRunAutomation() {
        online += mock(Player::class.java)
        val developer = bot("developer").also { online += it }
        `when`(developer.isBot).thenReturn(false)
        snapshots.start()
        assertTrue(snapshots.fleet().bots.isEmpty())

        `when`(developer.isAutomationActive).thenReturn(true)
        tick(BotDashboardSnapshots.FLEET_TICKS)

        assertTrue(snapshots.fleet().bots.single().automation)
    }

    @Test fun unreadableBotIsLeftOutAndTheOthersStay() {
        val broken = bot("broken")
        online += listOf(bot("first"), broken, bot("last"))
        `when`(broken.position).thenThrow(IllegalStateException("broken"))
        snapshots.start()
        assertEquals(listOf("first", "last"), snapshots.fleet().bots.map { it.username })
        assertEquals(mapOf("LUMBRIDGE" to 2), snapshots.fleet().zones)

        tick(BotDashboardSnapshots.FLEET_TICKS)

        assertEquals(listOf("first", "last"), snapshots.fleet().bots.map { it.username })
    }

    @Test fun unreadableBotIsLoggedOnce() {
        val warnings = ArrayList<String>()
        val appender = object : AbstractAppender("warnings", null, null, true, Property.EMPTY_ARRAY) {
            override fun append(event: LogEvent) {
                warnings += event.message.formattedMessage
            }
        }.apply { start() }
        val logger = LogManager.getLogger(BotDashboardSnapshots::class.java) as Logger
        val level = logger.level
        Configurator.setLevel(logger, Level.WARN)
        logger.addAppender(appender)
        try {
            for (name in listOf("first", "second")) {
                online += bot(name).also { `when`(it.position).thenThrow(IllegalStateException("broken")) }
            }
            snapshots.start()
            tick(BotDashboardSnapshots.FLEET_TICKS * 3)
        } finally {
            logger.removeAppender(appender)
            Configurator.setLevel(logger, level)
        }

        assertEquals(2, warnings.size, warnings.toString())
        assertTrue("first" in warnings[0] && "second" in warnings[1], warnings.toString())
    }

    @Test fun nextSnapshotFollowsLoginsAndLogouts() {
        online += bot("leaving")
        snapshots.start()
        val before = snapshots.fleet()
        online.clear()
        online += bot("arriving")

        tick(BotDashboardSnapshots.FLEET_TICKS - 1)
        assertSame(before, snapshots.fleet())
        tick(1)

        assertEquals(listOf("arriving"), snapshots.fleet().bots.map { it.username })
        assertEquals(listOf("leaving"), before.bots.map { it.username })
    }

    @Test fun disabledDashboardSchedulesNothing() {
        online += bot("idle")
        val disabled = BotDashboardSnapshots(world, false)

        disabled.start()

        verify(world, never()).schedule(any(Task::class.java))
        assertSame(BotFleetSnapshot.EMPTY, disabled.fleet())
    }

    @Test fun startingTwiceRefreshesOnce() {
        snapshots.start()
        snapshots.start()
        val first = snapshots.fleet()

        tick(1)
        assertSame(first, snapshots.fleet())
    }

    @Test fun snapshotIsImmutableAndSerialises() {
        online += bot("idle")
        snapshots.start()

        val snapshot = snapshots.fleet()
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.bots as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.zones as MutableMap).clear() }
        val json = GsonUtils.toJsonTree(snapshot).asJsonObject
        val row = json.getAsJsonArray("bots").single().asJsonObject
        assertEquals("idle", row.get("username").asString)
        assertEquals(30, row.get("total_level").asInt)
        assertEquals(1, json.getAsJsonObject("zones").get("LUMBRIDGE").asInt)
        assertEquals(snapshot.time.toString(), json.get("time").asString)
    }
}
