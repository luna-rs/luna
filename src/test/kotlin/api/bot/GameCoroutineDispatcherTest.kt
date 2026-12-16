package api.bot

import api.predef.gameService
import api.predef.world
import io.luna.LunaContext
import io.luna.game.plugin.PluginBootstrap
import io.luna.game.task.Task
import io.luna.game.task.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.*
import java.util.concurrent.Executor

/**
 * Exercises coroutine delays and timeouts against the world's task phase.
 *
 * @author lare96
 */
class GameCoroutineDispatcherTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bindScriptContext() {
            val bindings = PluginBootstrap::class.java.getDeclaredField("bindings").apply { isAccessible = true }
            if (bindings.get(null) == null) {
                PluginBootstrap(mock(LunaContext::class.java, RETURNS_DEEP_STUBS))
            }
        }
    }

    private val scope = CoroutineScope(GameCoroutineDispatcher)
    private val tasks = TaskManager()
    private var tick = 0L
    private var originalTick = 0L
    private var originalExecutor: Executor? = null

    @BeforeEach
    fun installClockAndTaskManager() {
        originalTick = world.currentTick
        originalExecutor = gameService.gameExecutor
        doAnswer { tick }.`when`(world).currentTick
        doReturn(Executor { it.run() }).`when`(gameService).gameExecutor
        doAnswer {
            tasks.schedule(it.getArgument(0))
            null
        }.`when`(world).schedule(any(Task::class.java))
    }

    @AfterEach
    fun restoreScriptContext() {
        scope.cancel()
        doReturn(originalTick).`when`(world).currentTick
        doReturn(originalExecutor).`when`(gameService).gameExecutor
        doNothing().`when`(world).schedule(any(Task::class.java))
    }

    private fun finishTick() {
        tasks.runTaskIteration()
        tick++
    }

    @ParameterizedTest
    @CsvSource("1, 1", "600, 1", "601, 2", "1200, 2", "1201, 3")
    fun delayWaitsForWholeTicksWhenStartedBeforeTheTaskPhase(millis: Long, ticks: Int) {
        val result = scope.async(start = CoroutineStart.UNDISPATCHED) {
            delay(millis)
            world.currentTick
        }

        repeat(ticks) {
            finishTick()
            assertFalse(result.isCompleted)
        }
        finishTick()

        assertTrue(result.isCompleted)
        assertEquals(ticks.toLong(), runBlocking { result.await() })
    }

    @Test
    fun delayStartedDuringTheTaskPhaseResumesOnTheNextTick() {
        var resumedOn: Long? = null
        tasks.schedule(object : Task(1) {
            override fun execute() {
                cancel()
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    delay(600)
                    resumedOn = world.currentTick
                }
            }
        })

        finishTick()
        assertNull(resumedOn)
        finishTick()
        assertEquals(1L, resumedOn)
    }

    @Test
    fun timeoutStartedBeforeTheTaskPhaseWaitsForTheNextTick() {
        val result = scope.async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull<Unit>(600) { awaitCancellation() }
            world.currentTick
        }

        finishTick()
        assertFalse(result.isCompleted)
        finishTick()

        assertTrue(result.isCompleted)
        assertEquals(1L, runBlocking { result.await() })
    }

    @ParameterizedTest
    @ValueSource(longs = [Long.MAX_VALUE - 1, Long.MAX_VALUE])
    fun veryLargeTimeoutAllowsItsBlockToSuspendAndComplete(millis: Long) {
        val result = scope.async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(millis) {
                delay(600)
                42
            }
        }

        finishTick()
        assertFalse(result.isCompleted)
        finishTick()

        assertTrue(result.isCompleted)
        assertEquals(42, runBlocking { result.await() })
    }
}
