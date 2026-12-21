package engine.bot.dashboard

import com.google.common.base.Ticker
import io.luna.Luna
import io.luna.game.TickTimes
import io.luna.game.model.World
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.BotManager
import io.luna.game.model.mob.bot.BotRepository
import io.luna.game.model.mob.bot.schedule.BotScheduleService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Tests [ServerMonitor], whose time only moves when a test moves it.
 *
 * @author cbartram
 */
class ServerMonitorTest {

    companion object {
        private const val MEBIBYTE = 1024L * 1024

        private val START = Instant.parse("2026-12-21T12:00:00Z")
    }

    private var now = START
    private var cpuTime = Duration.ofSeconds(90)
    private var container: MemoryUse? = MemoryUse(5000 * MEBIBYTE, 6144 * MEBIBYTE)

    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?) = this
        override fun instant() = now
    }

    private val ticker = object : Ticker() {
        override fun read() = Duration.between(Instant.EPOCH, now).toNanos()
    }

    private val ticks = TickTimes()
    private lateinit var world: World
    private lateinit var resources: ServerResources
    private lateinit var monitor: ServerMonitor

    @BeforeEach fun setup() {
        resources = mock(ServerResources::class.java)
        `when`(resources.cores).thenReturn(4)
        `when`(resources.cpuNanos()).thenAnswer { cpuTime.toNanos() }
        `when`(resources.heap()).thenReturn(MemoryUse(3000 * MEBIBYTE, 4608 * MEBIBYTE))
        `when`(resources.container()).thenAnswer { container }

        val real = mock(Player::class.java)
        val bot = mock(Player::class.java)
        `when`(bot.isBot).thenReturn(true)
        val bots = mock(BotRepository::class.java)
        `when`(bots.onlineCount).thenReturn(2)
        `when`(bots.savedNames).thenReturn(setOf("one", "two", "three"))
        val schedule = mock(BotScheduleService::class.java)
        `when`(schedule.populationTarget).thenReturn(500)
        val manager = mock(BotManager::class.java)
        `when`(manager.scheduleService).thenReturn(schedule)
        world = mock(World::class.java)
        `when`(world.playerMap).thenReturn(mapOf("real" to real, "bot" to bot, "other bot" to bot))
        `when`(world.bots).thenReturn(bots)
        `when`(world.botManager).thenReturn(manager)
        monitor = ServerMonitor(world, ticks, clock, ticker, resources)
    }

    private fun load() = monitor.snapshot().load

    /**
     * Lets a sample's time pass, in which the server works this long, and takes the sample.
     */
    private fun sampleAfter(cpu: Duration) {
        now += Duration.ofSeconds(ServerMonitor.SAMPLE_SECONDS)
        cpuTime += cpu
        monitor.sample()
    }

    @Test fun worldIsDescribed() {
        now += Duration.ofMinutes(5)

        val snapshot = monitor.snapshot()

        assertEquals(START, snapshot.onlineSince)
        assertEquals(1, snapshot.players)
        assertEquals(2, snapshot.bots)
        assertEquals(500, snapshot.botTarget)
        assertEquals(3, snapshot.botAccounts)
        assertEquals(Luna.settings().bots().experienceMultiplier(), snapshot.botExperience)
        assertEquals(Luna.settings().game().experienceMultiplier(), snapshot.playerExperience)
    }

    @Test fun limitsAreKnownBeforeTheFirstSample() {
        val load = load()

        assertNull(load.time)
        assertEquals(4, load.cores)
        assertEquals(6144, load.memoryLimit)
        assertEquals(4608, load.heapLimit)
        assertTrue(load.cpu.isEmpty() && load.memory.isEmpty() && load.tick.isEmpty() && load.slowestTick.isEmpty())
    }

    @Test fun sampleMeasuresWhatHappenedSinceTheLast() {
        sampleAfter(Duration.ofSeconds(30))
        ticks.add(40_000_000)
        ticks.add(81_400_000)
        container = MemoryUse(5100 * MEBIBYTE, 6144 * MEBIBYTE)
        sampleAfter(Duration.ofMillis(7350))

        val load = load()

        assertEquals(now, load.time)
        assertTrue(load.container)
        assertEquals(listOf(2.0, 0.49), load.cpu)
        assertEquals(listOf(5000, 5100), load.memory)
        assertEquals(3000, load.heap)
        assertEquals(listOf(null, 61), load.tick)
        assertEquals(listOf(null, 81), load.slowestTick)
    }

    @Test fun ticksOfTheStartDoNotCount() {
        val ticks = TickTimes()
        ticks.add(9_000_000_000)
        val monitor = ServerMonitor(world, ticks, clock, ticker, resources)
        ticks.add(50_000_000)

        now += Duration.ofSeconds(1)
        monitor.sample()

        assertEquals(listOf<Int?>(50), monitor.snapshot().load.slowestTick)
    }

    @Test fun heapStandsInForTheContainer() {
        container = null
        sampleAfter(Duration.ZERO)

        val load = load()

        assertFalse(load.container)
        assertEquals(listOf(3000), load.memory)
        assertEquals(4608, load.memoryLimit)
    }

    @Test fun oneHourIsKept() {
        repeat(300) { sampleAfter(Duration.ofSeconds(if (it < 60) 15 else 0)) }

        assertEquals(List(3600 / ServerMonitor.SAMPLE_SECONDS.toInt()) { 0.0 }, load().cpu)
    }

    @Test fun failureDoesNotEndTheSampling() {
        `when`(resources.cpuNanos()).thenThrow(NoClassDefFoundError("Expected by this test.")).thenReturn(cpuTime.toNanos())

        sampleAfter(Duration.ZERO)
        assertTrue(load().cpu.isEmpty())

        sampleAfter(Duration.ZERO)
        assertEquals(1, load().cpu.size)
    }
}
