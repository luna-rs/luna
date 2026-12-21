package engine.bot.dashboard

import api.bot.script.InventoryProductionFixtures
import io.luna.game.GameService
import io.luna.game.model.World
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
import org.mockito.Mockito.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import java.util.function.Supplier

/**
 * Tests following one bot, whose snapshots are shared by everybody who does.
 *
 * @author cbartram
 */
class BotWatchTest {
    companion object {
        private const val FLEET_TICKS = BotDashboardSnapshots.FLEET_TICKS

        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()
    }

    /**
     * Keeps every snapshot it is sent.
     */
    private class Watcher : Consumer<Optional<BotDetailSnapshot>> {
        val received = ArrayList<Optional<BotDetailSnapshot>>()

        override fun accept(bot: Optional<BotDetailSnapshot>) {
            received += bot
        }
    }

    private val tasks = TaskManager()
    private val syncTasks = ArrayList<Runnable>()
    private var currentTick = 0L
    private lateinit var world: World
    private lateinit var snapshots: BotDashboardSnapshots

    @BeforeEach fun setup() {
        world = mock(World::class.java)
        `when`(world.currentTick).thenAnswer { currentTick }
        `when`(world.getPlayer(anyString())).thenReturn(Optional.empty())
        doAnswer { tasks.schedule(it.getArgument(0)) }.`when`(world).schedule(any(Task::class.java))
        val game = mock(GameService::class.java)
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
        snapshots = BotDashboardSnapshots(world, game, { QUIET_SERVER }, true)
        snapshots.start()
    }

    private fun login(username: String) = BotDetailFixture(username).bot.also {
        `when`(world.getPlayer(username)).thenReturn(Optional.of(it))
    }

    private fun watch(username: String) = Watcher().also { snapshots.watch(username, it) }

    private fun tick(times: Int) = repeat(times) {
        syncTasks.toList().also { syncTasks.clear() }.forEach { it.run() }
        tasks.runTaskIteration()
        currentTick++
    }

    /**
     * Runs an action and returns the warnings that were logged meanwhile.
     */
    private fun warnings(action: () -> Unit): List<String> {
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
            action()
        } finally {
            logger.removeAppender(appender)
            Configurator.setLevel(logger, level)
        }
        return warnings
    }

    @Test fun nothingIsReadBeforeTheGameThreadGetsToIt() {
        login("worker")
        val watcher = watch("worker")

        verify(world, never()).getPlayer(anyString())
        assertTrue(watcher.received.isEmpty())
        tick(1)

        assertEquals("worker", watcher.received.first().orElseThrow().bot.username)
    }

    @Test fun everyWatcherOfABotGetsTheSameSnapshots() {
        login("worker")
        login("other")
        val watchers = List(3) { watch("worker") }
        tick(1)
        verify(world).getPlayer("worker")

        tick(FLEET_TICKS * 4)

        val received = watchers.map { it.received }
        assertEquals(5, received.first().size)
        for (other in received.drop(1)) {
            assertEquals(5, other.size)
            received.first().zip(other).forEach { (one, two) -> assertSame(one, two) }
        }
        verify(world, times(5)).getPlayer("worker")
        verify(world, never()).getPlayer("other")
    }

    @Test fun botIsNotBuiltTwiceOnTheTickItsWatchBegins() {
        login("worker")
        tick(FLEET_TICKS - 1)
        val watcher = watch("worker")

        syncTasks.toList().also { syncTasks.clear() }.forEach { it.run() }
        tasks.runTaskIteration()

        assertEquals(1, watcher.received.size)
        verify(world).getPlayer("worker")
        tick(FLEET_TICKS)
        assertEquals(2, watcher.received.size)
    }

    @Test fun lateWatcherAndRequestJoinTheLastSnapshot() {
        login("worker")
        val first = watch("worker")
        tick(FLEET_TICKS * 2)
        val latest = first.received.last()

        val late = watch("worker")
        val request = snapshots.detail("worker")
        syncTasks.forEach { it.run() }

        assertSame(latest, late.received.single())
        assertSame(latest, request.join())
    }

    @Test fun snapshotOfAnEarlierWatchIsNotReused() {
        login("worker")
        val early = watch("worker")
        tick(1)
        snapshots.unwatch("worker", early)

        val late = watch("worker")
        syncTasks.forEach { it.run() }

        assertNotSame(early.received.last(), late.received.single())
    }

    @Test fun buildingStopsWithTheLastWatcher() {
        login("worker")
        val first = watch("worker")
        val second = watch("worker")
        tick(1)
        snapshots.unwatch("worker", first)
        tick(FLEET_TICKS)
        assertEquals(1, first.received.size)
        assertEquals(2, second.received.size)

        snapshots.unwatch("worker", second)
        tick(FLEET_TICKS * 5)

        assertEquals(2, second.received.size)
        verify(world, times(2)).getPlayer("worker")
    }

    @Test fun watchThatEndsBeforeTheGameThreadGetsToItBuildsNothing() {
        login("worker")
        val watcher = watch("worker")
        snapshots.unwatch("worker", watcher)

        tick(FLEET_TICKS * 2)

        assertTrue(watcher.received.isEmpty())
        verify(world, never()).getPlayer(anyString())
    }

    @Test fun logoutAndLoginAreReported() {
        login("worker")
        val watcher = watch("worker")
        tick(1)
        `when`(world.getPlayer("worker")).thenReturn(Optional.empty())
        tick(FLEET_TICKS)
        assertTrue(watcher.received.last().isEmpty)

        // A bot that logs in again is another object.
        login("worker").let { `when`(it.combatLevel).thenReturn(40) }
        tick(FLEET_TICKS)
        assertEquals(40, watcher.received.last().orElseThrow().bot.combatLevel)
    }

    @Test fun unreadableBotIsLoggedOnceAndTheOthersGoOn() {
        val broken = login("broken")
        login("worker")
        `when`(broken.position).thenThrow(IllegalStateException("broken"))
        val unlucky = watch("broken")
        val watcher = watch("worker")

        val warnings = warnings { tick(FLEET_TICKS * 5 + 1) }

        assertEquals(1, warnings.size, warnings.toString())
        assertTrue("broken" in warnings.single())
        assertTrue(unlucky.received.isEmpty())
        assertTrue(watcher.received.size >= 5)
    }
}
