package api.bot.webwalk.walk

import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Keeps one queued movement plan per bot session. Separate estimates can compare different destinations at the same
 * time. Replacing a movement plan reuses its queued slot. Planning and future completion run outside the lock.
 *
 * @author lare96
 */
internal class WebWalkPlanQueue<Owner : Any>(private val executor: Executor) {
    /**
     * Identifies a planning operation and its result type.
     *
     * @author lare96
     */
    class Kind<T>(val label: String)

    private val slots = IdentityHashMap<Owner, MutableList<Slot>>()

    /**
     * Shares an identical queued or running plan. Each caller receives a future it can cancel independently.
     */
    fun <T> submit(owner: Owner, kind: Kind<T>, inputs: List<Any>, movement: Boolean = true,
                   plan: () -> T): CompletableFuture<T> {
        val waiter = CompletableFuture<T>()
        var launch = false
        var coalesced = false
        var displaced: Displaced? = null
        val slot: Slot
        val request: Request<T>
        synchronized(slots) {
            val owned = slots.getOrPut(owner) { ArrayList(1) }
            val existing = if (movement) {
                owned.firstOrNull { it.movement }
            } else {
                owned.firstOrNull { !it.movement && it.current?.matches(kind, inputs) == true }
                    ?: owned.firstOrNull { !it.movement && it.current == null }
            }
            slot = existing ?: Slot(owner, movement).also {
                owned.add(it)
                launch = true
            }
            val current = slot.current
            if (current != null && current.matches(kind, inputs)) {
                // The shared kind token binds both requests to the same result type.
                @Suppress("UNCHECKED_CAST")
                request = current as Request<T>
                coalesced = true
            } else {
                displaced = displace(slot)
                request = Request(kind, inputs, plan)
                slot.queued = request
            }
            request.waiters.add(waiter)
        }

        waiter.whenComplete { _, _ ->
            if (waiter.isCancelled) cancelWaiter(slot, request, waiter)
        }
        if (coalesced) WebWalkPlanningEvent.disposition(kind.label, "coalesced")
        displaced?.complete()
        if (launch) schedule(slot)
        return waiter
    }

    /**
     * Releases a superseded plan when the new destination can be accepted without planning.
     */
    fun supersede(owner: Owner) {
        val displaced = synchronized(slots) { slots[owner]?.firstOrNull { it.movement }?.let(::displace) }
        displaced?.complete()
    }

    private fun displace(slot: Slot): Displaced? {
        val current = slot.current ?: return null
        if (current.superseded) return null
        val wasQueued = slot.queued === current
        slot.queued = null
        current.superseded = true
        return Displaced(current, wasQueued, current.takeWaiters())
    }

    private fun <T> cancelWaiter(slot: Slot, request: Request<T>, waiter: CompletableFuture<T>) {
        val removed = synchronized(slots) {
            request.waiters.remove(waiter)
            if (slot.queued === request && request.waiters.isEmpty()) {
                slot.queued = null
                true
            } else false
        }
        if (removed) WebWalkPlanningEvent.disposition(request.kind.label, "cancelled_queued", request.queuedAt)
    }

    private fun schedule(slot: Slot) {
        try {
            executor.execute(slot)
        } catch (failure: RejectedExecutionException) {
            val waiters = synchronized(slots) {
                release(slot)
                slot.queued?.takeWaiters().orEmpty().also { slot.queued = null }
            }
            waiters.forEach { it.completeExceptionally(failure) }
        }
    }

    private fun runSlot(slot: Slot) {
        val request = synchronized(slots) {
            val queued = slot.queued
            slot.queued = null
            if (queued == null || queued.waiters.all { it.isCancelled }) {
                release(slot)
                if (queued != null) {
                    WebWalkPlanningEvent.disposition(queued.kind.label, "cancelled_queued", queued.queuedAt)
                }
                return
            }
            slot.running = queued
            queued
        }
        execute(slot, request)
    }

    private fun <T> execute(slot: Slot, request: Request<T>) {
        val outcome = runCatching { WebWalkPlanningEvent.measure(request.kind.label, request.queuedAt, request.plan) }
        val hasNext: Boolean
        val waiters = synchronized(slots) {
            slot.running = null
            hasNext = slot.queued != null
            if (!hasNext) release(slot)
            request.takeWaiters()
        }
        if (hasNext) schedule(slot)
        outcome.fold(
            onSuccess = { value -> waiters.forEach { it.complete(value) } },
            onFailure = { failure -> waiters.forEach { it.completeExceptionally(failure) } }
        )
    }

    private fun release(slot: Slot) {
        val owned = slots.getValue(slot.owner)
        owned.remove(slot)
        if (owned.isEmpty()) slots.remove(slot.owner)
    }

    /**
     * A reusable executor task for one bot, with state guarded by the slot map.
     *
     * @author lare96
     */
    private inner class Slot(val owner: Owner, val movement: Boolean) : Runnable {
        var queued: Request<*>? = null
        var running: Request<*>? = null
        val current: Request<*>?
            get() = queued ?: running

        override fun run() = runSlot(this)
    }

    /**
     * A snapshot of the work and the callers waiting for its result.
     *
     * @author lare96
     */
    private class Request<T>(val kind: Kind<T>, val inputs: List<Any>, val plan: () -> T) {
        val queuedAt = WebWalkPlanningEvent.queuedAt()
        val waiters = ArrayList<CompletableFuture<T>>(1)
        var superseded = false

        fun matches(kind: Kind<*>, inputs: List<Any>): Boolean =
            !superseded && this.kind === kind && this.inputs == inputs

        fun takeWaiters(): List<CompletableFuture<T>> = waiters.toList().also { waiters.clear() }
    }

    /**
     * Detached callers that can be notified after releasing the lock.
     *
     * @author lare96
     */
    private class Displaced(val request: Request<*>, val wasQueued: Boolean,
                            val waiters: List<CompletableFuture<*>>) {
        fun complete() {
            if (wasQueued) {
                WebWalkPlanningEvent.disposition(request.kind.label, "superseded_queued", request.queuedAt)
            } else {
                WebWalkPlanningEvent.disposition(request.kind.label, "superseded_running")
            }
            waiters.forEach { it.completeExceptionally(WebWalkPlanSupersededException()) }
        }
    }
}

/**
 * Ends an obsolete plan without making the caller retry or recover toward the old destination.
 *
 * @author lare96
 */
internal class WebWalkPlanSupersededException : CancellationException("A newer web walk replaced this plan.")
