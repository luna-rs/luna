package io.luna.game;

import java.util.LongSummaryStatistics;

/**
 * How long the ticks of the game took. The game thread adds each one, and one reader takes them from time to time, from
 * any thread. It uses no more memory while nobody does.
 *
 * @author cbartram
 */
public final class TickTimes {

    private LongSummaryStatistics times = new LongSummaryStatistics();

    /**
     * Adds a tick.
     *
     * @param nanos How long it took.
     */
    public synchronized void add(long nanos) {
        times.accept(nanos);
    }

    /**
     * Sums up the ticks since the last call, or since the start, and begins anew.
     *
     * @return The number of ticks and how many nanoseconds they took. The caller owns it.
     */
    public synchronized LongSummaryStatistics take() {
        LongSummaryStatistics taken = times;
        times = new LongSummaryStatistics();
        return taken;
    }
}
