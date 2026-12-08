package api.bot.webwalk.walk

import jdk.jfr.Event
import jdk.jfr.EventType
import jdk.jfr.Label
import jdk.jfr.Name
import jdk.jfr.StackTrace
import jdk.jfr.Timespan

/**
 * Records worker time as the event duration and queue wait as a separate field.
 *
 * @author lare96
 */
@Name("luna.WebWalkPlanning")
@Label("Web walk planning")
@StackTrace(false)
internal class WebWalkPlanningEvent : Event() {
    @JvmField var kind: String = ""
    @JvmField var outcome: String = ""
    @Timespan(Timespan.NANOSECONDS)
    @JvmField var queueWait: Long = 0

    companion object {
        private val type = EventType.getEventType(WebWalkPlanningEvent::class.java)

        fun queuedAt(): Long? = if (type.isEnabled) System.nanoTime() else null

        fun disposition(kind: String, outcome: String, queuedAt: Long? = null) {
            if (!type.isEnabled) return
            val event = WebWalkPlanningEvent()
            event.kind = kind
            event.outcome = outcome
            if (queuedAt != null) event.queueWait = System.nanoTime() - queuedAt
            event.commit()
        }

        inline fun <T> measure(kind: String, queuedAt: Long?, plan: () -> T): T {
            if (queuedAt == null) return plan()
            val event = WebWalkPlanningEvent()
            event.kind = kind
            event.queueWait = System.nanoTime() - queuedAt
            event.outcome = "planned"
            event.begin()
            try {
                return plan()
            } catch (failure: Throwable) {
                event.outcome = "error"
                throw failure
            } finally {
                event.commit()
            }
        }
    }
}

/**
 * Records a scripted web walk's terminal outcome after its retry and recovery handling.
 *
 * @author lare96
 */
@Name("luna.WebWalkOutcome")
@Label("Web walk outcome")
@StackTrace(false)
internal class WebWalkOutcomeEvent : Event() {
    @JvmField var outcome: String = ""

    companion object {
        private val type = EventType.getEventType(WebWalkOutcomeEvent::class.java)

        fun record(outcome: String) {
            if (!type.isEnabled) return
            val event = WebWalkOutcomeEvent()
            event.outcome = outcome
            event.commit()
        }
    }
}
