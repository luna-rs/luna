package engine.bot.dashboard

import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.script.DynamicBotScript
import api.bot.script.InventoryProductionFixtures
import api.bot.script.ZonedBotScript
import api.bot.zone.SubZone
import api.bot.zone.Zone
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.GameService
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.item.economy.WorldEconomy
import io.luna.game.model.mob.MobList
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotDiaryMemory.Standing
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.script.BotScriptManager
import io.luna.game.model.mob.bot.script.BotScriptStack
import io.luna.game.task.Task
import io.luna.game.task.TaskManager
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
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import java.util.function.Supplier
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
    private val syncTasks = ArrayList<Runnable>()
    private val published = ArrayList<BotFleetSnapshot>()
    private val watcher = Consumer<BotFleetSnapshot> { published += it }
    private var now = Instant.parse("2026-12-18T12:00:00Z")
    private lateinit var world: World
    private lateinit var game: GameService
    private lateinit var news: BotNews
    private lateinit var snapshots: BotDashboardSnapshots

    @Suppress("UNCHECKED_CAST")
    @BeforeEach fun setup() {
        val players = mock(MobList::class.java) as MobList<Player>
        `when`(players.iterator()).thenAnswer { online.iterator() }
        world = mock(World::class.java)
        `when`(world.players).thenReturn(players)
        `when`(world.currentTick).thenReturn(77L)
        doAnswer { tasks.schedule(it.getArgument(0)) }.`when`(world).schedule(any(Task::class.java))
        game = mock(GameService::class.java)
        doAnswer { call ->
            val result = CompletableFuture<Any?>()
            syncTasks += Runnable {
                try {
                    result.complete(call.getArgument<Supplier<*>>(0).get())
                } catch (e: Exception) {
                    result.completeExceptionally(e)
                }
            }
            result
        }.`when`(game).sync(any<Supplier<Any?>>())
        news = BotNews(clock)
        snapshots = BotDashboardSnapshots(world, game, { QUIET_SERVER }, true, clock, news)
        snapshots.watch(watcher)
    }

    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }

    /**
     * The last snapshot that was sent to the watcher.
     */
    private fun fleet() = published.last()

    /**
     * Runs what other threads asked of the game thread.
     */
    private fun sync() = syncTasks.toList().also { syncTasks.clear() }.forEach { it.run() }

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

        val snapshot = fleet()
        assertEquals(77L, snapshot.tick)
        assertSame(QUIET_SERVER, snapshot.server)
        assertEquals(listOf(BotFleetRow("idle", 3, 30, BotPersonality.DEFAULT.type.name, null, null, "LUMBRIDGE", null,
            DashboardPosition(3222, 3219, 1), false)), snapshot.bots)
        assertTrue(snapshot.activities.isEmpty())
        assertTrue(snapshot.scripts.isEmpty())
        assertEquals(mapOf("LUMBRIDGE" to 1), snapshot.zones)
    }

    @Test fun workingBotShowsItsActivityScriptAndWorkingZone() {
        val bot = bot("worker").also { online += it }
        bot.memory.diary.begin("TRADING", Standing(0, 0, 0))
        val script = run(bot, MarketScript(bot))
        snapshots.start()

        val travelling = fleet().bots.single()
        assertEquals("TRADING", travelling.activity)
        assertEquals("MarketScript", travelling.script)
        assertEquals("LUMBRIDGE", travelling.zone)
        assertNull(travelling.subZone)

        workIn(script, SubZone.SEERS_VILLAGE_MARKETPLACE)
        tick(BotDashboardSnapshots.FLEET_TICKS)

        val working = fleet().bots.single()
        assertEquals("SEERS_VILLAGE", working.zone)
        assertEquals("SEERS_VILLAGE_MARKETPLACE", working.subZone)
    }

    @Test fun rowTellsHowTheActivityIsGoing() {
        val bot = bot("miner").also { online += it }
        var played = 0L
        val memory = BotMemory({ played }, { 0L }, { BotPersonality.DEFAULT })
        `when`(bot.memory).thenReturn(memory)
        bot.skills.isFiringEvents = false
        memory.diary.begin("TRAINING_SKILLS", Standing(bot.skills.sumOf { it.experience.toLong() }, 30, 0))
        memory.goals.setAim(Skill.MINING, 15, "iron", 1)
        played = 59_000
        snapshots.start()
        val early = fleet().bots.single()
        assertEquals(listOf(0, null), listOf(early.minutes, early.hourlyExperience))
        assertEquals(FleetAim("Mining", 1, 15), early.aim)

        played = 1_800_000
        bot.skills.getSkill(Skill.MINING).experience += 600.0
        tick(BotDashboardSnapshots.FLEET_TICKS)

        val later = fleet().bots.single()
        assertEquals(30, later.minutes)
        assertEquals(1200L, later.hourlyExperience)
    }

    @Test fun wealthIsPricedAgainOnlyAfterAWhile() {
        val bot = bot("rich").also { online += it }
        val economy = mock(WorldEconomy::class.java)
        `when`(economy.peekPrice(995)).thenReturn(1L)
        `when`(economy.peekPrice(1333)).thenReturn(25_000L)
        `when`(world.economy).thenReturn(economy)
        bot.itemTracker.add(995, 900)
        bot.itemTracker.add(1333, 2)
        snapshots.start()
        assertEquals(50_900L, fleet().bots.single().wealth)

        bot.itemTracker.add(995, 100)
        `when`(world.currentTick).thenReturn(77L + BotWealth.LEAST_TICKS - 1)
        tick(BotDashboardSnapshots.FLEET_TICKS)
        assertEquals(50_900L, fleet().bots.single().wealth)

        `when`(world.currentTick).thenReturn(77L + 2 * BotWealth.LEAST_TICKS)
        tick(BotDashboardSnapshots.FLEET_TICKS)
        assertEquals(51_000L, fleet().bots.single().wealth)
    }

    @Test fun anonymousScriptGoesByTheClassThatDeclaresIt() {
        val bot = bot("dynamic").also { online += it }
        run(bot, object : DynamicBotScript(bot) {
            override suspend fun run(): Boolean = true
        })

        snapshots.start()

        assertEquals("BotDashboardSnapshotsTest", fleet().bots.single().script)
        assertEquals(mapOf("BotDashboardSnapshotsTest" to 1), fleet().scripts)
    }

    @Test fun countsAddUpBotsByActivityZoneAndScript() {
        val bots = listOf("a", "b", "c").map { bot(it) }.onEach { online += it }
        bots.take(2).forEach { workIn(run(it, MarketScript(it)), SubZone.SEERS_VILLAGE_MARKETPLACE) }
        bots[0].memory.diary.begin("TRADING", Standing(0, 0, 0))
        bots[1].memory.diary.begin("TRADING", Standing(0, 0, 0))
        bots[2].memory.diary.begin("SKILLING", Standing(0, 0, 0))

        snapshots.start()

        val snapshot = fleet()
        assertEquals(mapOf("TRADING" to 2, "SKILLING" to 1), snapshot.activities)
        assertEquals(mapOf("SEERS_VILLAGE" to 2, "LUMBRIDGE" to 1), snapshot.zones)
        assertEquals(mapOf("MarketScript" to 2), snapshot.scripts)
    }

    @Test fun humansAreListedOnlyWhileTheyRunAutomation() {
        online += mock(Player::class.java)
        val developer = bot("developer").also { online += it }
        `when`(developer.isBot).thenReturn(false)
        snapshots.start()
        assertTrue(fleet().bots.isEmpty())

        `when`(developer.isAutomationActive).thenReturn(true)
        tick(BotDashboardSnapshots.FLEET_TICKS)

        assertTrue(fleet().bots.single().automation)
    }

    @Test fun unreadableBotIsLeftOutAndTheOthersStay() {
        val broken = bot("broken")
        online += listOf(bot("first"), broken, bot("last"))
        `when`(broken.position).thenThrow(IllegalStateException("broken"))
        snapshots.start()
        assertEquals(listOf("first", "last"), fleet().bots.map { it.username })
        assertEquals(mapOf("LUMBRIDGE" to 2), fleet().zones)

        tick(BotDashboardSnapshots.FLEET_TICKS)

        assertEquals(listOf("first", "last"), fleet().bots.map { it.username })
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
        val before = fleet()
        online.clear()
        online += bot("arriving")

        tick(BotDashboardSnapshots.FLEET_TICKS - 1)
        assertSame(before, fleet())
        tick(1)

        assertEquals(listOf("arriving"), fleet().bots.map { it.username })
        assertEquals(listOf("leaving"), before.bots.map { it.username })
    }

    @Test fun disabledDashboardSchedulesNothing() {
        online += bot("idle")
        val disabled = BotDashboardSnapshots(world, game, { QUIET_SERVER }, false, clock)
        disabled.watch(watcher)

        disabled.start()

        verify(world, never()).schedule(any(Task::class.java))
        assertTrue(published.isEmpty())
    }

    @Test fun startingTwiceRefreshesOnce() {
        snapshots.start()
        snapshots.start()
        val first = fleet()

        tick(1)
        assertSame(first, fleet())
    }

    @Test fun snapshotIsImmutable() {
        online += bot("idle")
        snapshots.start()

        val snapshot = fleet()
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.bots as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.zones as MutableMap).clear() }
    }

    @Test fun newsIsRepeatedWithTheSameNumbers() {
        val bot = bot("worker").also { online += it }
        news.killed(bot, bot("first"))
        snapshots.start()
        val before = fleet().news
        assertEquals(listOf("first"), before.map { it.victim })

        news.killed(bot, bot("second"))
        tick(BotDashboardSnapshots.FLEET_TICKS)

        assertEquals(listOf("first"), before.map { it.victim })
        assertEquals(listOf("first", "second"), fleet().news.map { it.victim })
        assertEquals(before.single(), fleet().news.first())
    }

    @Test fun nothingIsBuiltWhileNobodyWatches() {
        snapshots.unwatch(watcher)
        snapshots.start()
        tick(BotDashboardSnapshots.FLEET_TICKS * 3)
        verify(world, never()).players

        snapshots.watch(watcher)
        tick(BotDashboardSnapshots.FLEET_TICKS)
        assertEquals(1, published.size)

        snapshots.unwatch(watcher)
        tick(BotDashboardSnapshots.FLEET_TICKS * 3)
        assertEquals(1, published.size)
        verify(world).players
    }

    @Test fun everyWatcherGetsTheSameSnapshot() {
        val other = ArrayList<BotFleetSnapshot>()
        snapshots.watch { other += it }

        snapshots.start()

        assertSame(fleet(), other.single())
        verify(world).players
    }

    @Test fun currentSnapshotIsBuiltOnTheGameThreadWhileNobodyWatches() {
        snapshots.unwatch(watcher)
        snapshots.start()
        online += bot("first")

        val first = snapshots.current()
        assertFalse(first.isDone)
        verify(world, never()).players
        sync()
        assertEquals(listOf("first"), first.join().bots.map { it.username })

        online.clear()
        online += bot("second")
        now += Duration.ofHours(1)
        val second = snapshots.current()
        assertFalse(second.isDone, "An hour old snapshot was passed off as current.")
        sync()
        assertEquals(listOf("second"), second.join().bots.map { it.username })
    }

    @Test fun currentSnapshotIsReusedForTwoTicks() {
        snapshots.start()
        assertSame(fleet(), snapshots.current().join())

        now += Duration.ofMillis(600L * BotDashboardSnapshots.FLEET_TICKS)
        assertSame(fleet(), snapshots.current().join())

        now += Duration.ofMillis(1)
        assertFalse(snapshots.current().isDone)
    }

    @Test fun currentSnapshotSurvivesTheClockBeingSetBack() {
        snapshots.start()
        now -= Duration.ofHours(1)
        assertFalse(snapshots.current().isDone)
    }

    @Test fun waitingRequestsShareOneBuild() {
        val impatient = snapshots.current()
        val patient = snapshots.current()
        assertEquals(1, syncTasks.size)
        impatient.completeExceptionally(IllegalStateException("gave up"))

        sync()

        assertEquals(77L, patient.join().tick)
        verify(world).players
    }

    @Test fun failedBuildIsNotSharedWithLaterRequests() {
        `when`(world.currentTick).thenThrow(IllegalStateException("broken")).thenReturn(77L)
        val failed = snapshots.current()
        sync()
        assertTrue(failed.isCompletedExceptionally)

        val retried = snapshots.current()
        sync()

        assertEquals(77L, retried.join().tick)
    }
}
