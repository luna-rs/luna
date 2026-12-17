
package api.bot

import api.predef.*
import com.google.common.primitives.Ints
import io.luna.game.task.Task
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.NonDisposableHandle
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

/**
 * A [CoroutineDispatcher] that schedules coroutine execution through Luna's game-thread services.
 *
 * Regular coroutine continuations are submitted to the game executor, while yielded continuations
 * are scheduled through the game service's yield mechanism. Both dispatch paths wrap their tasks
 * to handle exceptions during execution.
 *
 * Cancellation exceptions cancel the associated coroutine context and are logged. Other exceptions
 * are logged without explicitly cancelling the context.
 *
 * Delays and timeouts are counted in whole game ticks, rounded up, and resume during the world's task
 * phase. Without this, `delay` waits on a background timer and then for the start of the next tick, so the
 * same delay can take one tick or two depending on when the timer fires.
 *
 * @author lare96
 */
@OptIn(InternalCoroutinesApi::class)
object GameCoroutineDispatcher : CoroutineDispatcher(), Delay {

    /**
     * Resumes [continuation] after [timeMillis], rounded up to whole game ticks.
     *
     * @param timeMillis The delay in milliseconds.
     * @param continuation The suspended coroutine to resume.
     */
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val handle = scheduleAfter(timeMillis) { continuation.resume(Unit) }
        continuation.invokeOnCancellation { handle.dispose() }
    }

    /**
     * Runs [block] after [timeMillis], rounded up to whole game ticks. Used by `withTimeout` and
     * `withTimeoutOrNull`.
     *
     * @param timeMillis The timeout in milliseconds.
     * @param block The timeout action.
     * @param context The context of the coroutine that started the timeout.
     * @return A handle that cancels the timeout.
     */
    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle =
        scheduleAfter(timeMillis) { block.run() }

    /**
     * Schedules [action] to run once on the game thread after [timeMillis], rounded up to whole ticks.
     * Measures elapsed ticks from game-thread scheduling because the task manager can visit a new task
     * during the same tick. Disposing the handle signals cancellation without mutating a task off-thread.
     */
    private fun scheduleAfter(timeMillis: Long, action: () -> Unit): DisposableHandle {
        if (timeMillis == Long.MAX_VALUE) return NonDisposableHandle
        val ticks = (timeMillis.coerceAtLeast(1) - 1) / TICK_MILLIS + 1
        val disposed = AtomicBoolean()
        gameService.gameExecutor.execute {
            if (disposed.get()) return@execute
            val startTick = world.currentTick
            world.schedule(object : Task(Ints.saturatedCast(ticks)) {
                override fun onProcess() {
                    if (disposed.get()) cancel()
                }

                override fun execute() {
                    val remaining = ticks - (world.currentTick - startTick)
                    if (remaining > 0) {
                        delay = Ints.saturatedCast(remaining)
                        return
                    }
                    cancel()
                    if (disposed.compareAndSet(false, true)) action()
                }
            })
        }
        return DisposableHandle { disposed.set(true) }
    }

    /**
     * The length of one game tick in milliseconds.
     */
    private const val TICK_MILLIS = 600L

    /**
     * Schedules a coroutine continuation for execution on the game thread.
     *
     * Submits the continuation to the game executor through [wrap], ensuring exceptions thrown
     * during execution are handled by the dispatcher's exception wrapper.
     *
     * @param context The coroutine context associated with the continuation.
     * @param block The continuation to execute.
     */
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        // Dispatch cancellation cleanup to the game thread too.
        gameService.gameExecutor.execute(wrap(context, block))
    }

    /**
     * Schedules a yielded coroutine continuation through the game service.
     *
     * Uses the game service's yield mechanism rather than the regular executor dispatch path.
     * The continuation is wrapped with the same exception handling used by [dispatch].
     *
     * @param context The coroutine context associated with the yielded continuation.
     * @param block The continuation to execute after yielding.
     */
    @OptIn(InternalCoroutinesApi::class)
    override fun dispatchYield(context: CoroutineContext, block: Runnable) {
        gameService.yield(wrap(context, block))
    }

    /**
     * Wraps a coroutine continuation with exception handling.
     *
     * Executes the continuation and catches any exceptions it throws. A [CancellationException]
     * cancels the associated coroutine context and is logged. Other [Throwable] instances are
     * logged without being rethrown or explicitly cancelling the context.
     *
     * @param context The coroutine context to cancel if a cancellation exception occurs.
     * @param block The continuation to execute.
     * @return A runnable that executes the continuation with exception handling.
     */
    private fun wrap(context: CoroutineContext, block: Runnable): Runnable =
        Runnable {
            try {
                block.run()
            } catch (e: CancellationException) {
                context.cancel(e)
                logger.catching(e)
            } catch (e: Throwable) {
                logger.catching(e)
            }
        }
}
