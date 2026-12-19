package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.time.Duration;

/**
 * Makes somebody wait after repeated failed sign ins, for twice as long after each further one. Who that is depends on
 * the key: the address they come from or the account they try. Safe to use from any thread.
 *
 * @author cbartram
 */
final class SignInThrottle {

    /**
     * How many sign ins may fail before the next one has to wait.
     */
    static final int FREE_FAILURES = 5;

    /**
     * The longest wait, which also bounds how long somebody can keep others with the same key from signing in.
     */
    static final Duration LONGEST_WAIT = Duration.ofMinutes(1);

    /**
     * How long a key is remembered after its last failure.
     */
    static final Duration MEMORY = Duration.ofMinutes(15);

    /**
     * How many sign ins failed, and when the next one may be tried.
     */
    private record Failures(int count, long retryAt) {
    }

    private final Ticker ticker;

    /**
     * Failures by key, bounded so that no number of keys can fill the memory.
     */
    private final Cache<String, Failures> failures;

    /**
     * @param ticker Tells how long somebody has waited.
     */
    SignInThrottle(Ticker ticker) {
        this.ticker = ticker;
        failures = CacheBuilder.newBuilder().ticker(ticker).expireAfterWrite(MEMORY).maximumSize(10_000).build();
    }

    /**
     * @return How many seconds are left before this key may try again, or zero.
     */
    long secondsLeft(String key) {
        Failures known = failures.getIfPresent(key);
        long left = known == null ? 0 : known.retryAt - ticker.read();
        return left <= 0 ? 0 : Math.ceilDiv(left, Duration.ofSeconds(1).toNanos());
    }

    /**
     * Counts a failed sign in.
     */
    void failed(String key) {
        failures.asMap().compute(key, (same, known) -> {
            int count = known == null ? 1 : known.count + 1;
            return new Failures(count, ticker.read() + waitAfter(count).toNanos());
        });
    }

    /**
     * Forgets the failures of a key that signed in.
     */
    void succeeded(String key) {
        failures.invalidate(key);
    }

    private static Duration waitAfter(int count) {
        if (count < FREE_FAILURES) {
            return Duration.ZERO;
        }
        Duration wait = Duration.ofSeconds(1L << Math.min(count - FREE_FAILURES, 30));
        return wait.compareTo(LONGEST_WAIT) < 0 ? wait : LONGEST_WAIT;
    }
}
