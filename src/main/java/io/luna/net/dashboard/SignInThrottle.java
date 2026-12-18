package io.luna.net.dashboard;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.time.Duration;

/**
 * Makes an address wait after repeated wrong tokens, for twice as long after each further one. Safe to use from any
 * thread.
 *
 * @author cbartram
 */
final class SignInThrottle {

    /**
     * How many wrong tokens an address may send before it has to wait.
     */
    static final int FREE_FAILURES = 5;

    /**
     * The longest wait, which also bounds how long somebody can keep others at the same address from signing in.
     */
    static final Duration LONGEST_WAIT = Duration.ofMinutes(1);

    /**
     * How long an address is remembered after its last wrong token.
     */
    static final Duration MEMORY = Duration.ofMinutes(15);

    /**
     * The wrong tokens an address has sent, and when it may try again.
     */
    private record Failures(int count, long retryAt) {
    }

    private final Ticker ticker;

    /**
     * Failures by address, bounded so that no number of addresses can fill the memory.
     */
    private final Cache<String, Failures> failures;

    /**
     * @param ticker Tells how long an address has waited.
     */
    SignInThrottle(Ticker ticker) {
        this.ticker = ticker;
        failures = CacheBuilder.newBuilder().ticker(ticker).expireAfterWrite(MEMORY).maximumSize(10_000).build();
    }

    /**
     * @return How many seconds an address has to wait before it may try again, or zero.
     */
    long secondsLeft(String address) {
        Failures known = failures.getIfPresent(address);
        long left = known == null ? 0 : known.retryAt - ticker.read();
        return left <= 0 ? 0 : Math.ceilDiv(left, Duration.ofSeconds(1).toNanos());
    }

    /**
     * Counts a wrong token.
     */
    void failed(String address) {
        failures.asMap().compute(address, (key, known) -> {
            int count = known == null ? 1 : known.count + 1;
            return new Failures(count, ticker.read() + waitAfter(count).toNanos());
        });
    }

    /**
     * Forgets the wrong tokens of an address that signed in.
     */
    void succeeded(String address) {
        failures.invalidate(address);
    }

    private static Duration waitAfter(int count) {
        if (count < FREE_FAILURES) {
            return Duration.ZERO;
        }
        Duration wait = Duration.ofSeconds(1L << Math.min(count - FREE_FAILURES, 30));
        return wait.compareTo(LONGEST_WAIT) < 0 ? wait : LONGEST_WAIT;
    }
}
