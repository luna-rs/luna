package io.luna.util.logging;

import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.TimeoutException;
import com.lmax.disruptor.dsl.Disruptor;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.Core;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.AppenderControl;
import org.apache.logging.log4j.core.config.AppenderRef;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.plugins.Plugin;
import org.apache.logging.log4j.core.config.plugins.PluginAttribute;
import org.apache.logging.log4j.core.config.plugins.PluginConfiguration;
import org.apache.logging.log4j.core.config.plugins.PluginElement;
import org.apache.logging.log4j.core.config.plugins.PluginFactory;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * Hands log events to a dedicated writer and counts events dropped under load or on write failure.
 *
 * @author lare96
 */
@Plugin(name = "LunaQueue", category = Core.CATEGORY_NAME, elementType = Appender.ELEMENT_TYPE)
public final class QueuedLogAppender extends AbstractAppender {

    private static final int CAPACITY = 8192;
    private static final LongAdder routineLoss = new LongAdder();
    private static final LongAdder auditLoss = new LongAdder();

    /**
     * Holds an immutable event until the consumer finishes with the slot.
     *
     * @author lare96
     */
    private static final class Slot {
        private LogEvent event;
    }

    private final Disruptor<Slot> writer;
    private final AppenderRef[] refs;
    private final Configuration config;
    private final LongAdder loss;
    private RingBuffer<Slot> queue;
    private boolean drainedOnStop = true;

    private QueuedLogAppender(String name, AppenderRef[] refs, Configuration config, LongAdder loss) {
        super(name, null, null, true, Property.EMPTY_ARRAY);
        this.loss = loss;
        this.refs = refs;
        this.config = config;
        writer = new Disruptor<>(Slot::new, CAPACITY, Thread.ofPlatform().daemon().name("Log-" + name).factory());
    }

    /**
     * Resolves the configured destinations with their usual Log4j filters.
     */
    @PluginFactory
    public static QueuedLogAppender create(@PluginAttribute("name") String name,
                                          @PluginAttribute("audit") boolean audit,
                                          @PluginElement("AppenderRef") AppenderRef[] refs,
                                          @PluginConfiguration Configuration config) {
        return new QueuedLogAppender(name, refs, config, audit ? auditLoss : routineLoss);
    }

    @Override
    public void start() {
        var targets = new AppenderControl[refs.length];
        for (int i = 0; i < refs.length; i++) {
            AppenderRef ref = refs[i];
            Appender target = config.getAppender(ref.getRef());
            if (target == null) {
                throw new IllegalStateException("Missing logging destination " + ref.getRef());
            }
            targets[i] = new AppenderControl(target, ref.getLevel(), ref.getFilter());
        }
        writer.handleEventsWith((slot, sequence, endOfBatch) -> {
            try {
                for (AppenderControl target : targets) {
                    try {
                        target.callAppender(slot.event);
                    } catch (RuntimeException failure) {
                        loss.increment();
                    }
                }
            } finally {
                slot.event = null;
            }
        });
        queue = writer.start();
        super.start();
    }

    @Override
    public void append(LogEvent event) {
        if (!isStarted() || !queue.tryPublishEvent((slot, sequence, snapshot) -> slot.event = snapshot,
                Log4jLogEvent.createMemento(event, false))) {
            loss.increment();
        }
    }

    @Override
    public synchronized boolean stop(long timeout, TimeUnit unit) {
        if (!isStarted()) return drainedOnStop;
        setStopping();
        try {
            writer.shutdown(Math.min(unit.toMillis(timeout), 5000), TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            drainedOnStop = false;
            loss.add(queue.getBufferSize() - queue.remainingCapacity());
            writer.halt();
            setStopped();
            return false;
        }
        setStopped();
        return true;
    }

    /**
     * Returns the cumulative count of routine log deliveries dropped by this process.
     */
    public static long routineLoss() {
        return routineLoss.sum();
    }

    /**
     * Returns the cumulative count of gain audit deliveries dropped by this process.
     */
    public static long auditLoss() {
        return auditLoss.sum();
    }
}
