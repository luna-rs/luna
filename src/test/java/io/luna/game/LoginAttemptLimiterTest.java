package io.luna.game;

import com.google.common.base.Ticker;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the bounded retry windows without sending or building a login packet.
 *
 * @author lare96
 */
final class LoginAttemptLimiterTest {
    @Test
    void sourceLimitAppliesAcrossAccountsAndExpiresWithoutExtendingOnRejection() {
        var clock = new MutableTicker();
        var limiter = new LoginAttemptLimiter(clock);
        var source = "192.0.2.10";
        for (int i = 0; i < LoginAttemptLimiter.MAX_SOURCE_FAILURES; i++) {
            var account = "player" + i;
            assertTrue(limiter.allow(source, account));
            limiter.recordFailure(source, account);
        }
        assertFalse(limiter.allow(source, "ordinary"));
        assertTrue(limiter.allow("192.0.2.11", "ordinary"));
        clock.advance(LoginAttemptLimiter.FAILURE_WINDOW.minusSeconds(1));
        assertFalse(limiter.allow(source, "ordinary"));
        clock.advance(Duration.ofSeconds(1));
        assertTrue(limiter.allow(source, "ordinary"));
    }

    @Test
    void accountLimitAppliesAcrossSourcesAndAllowsPeriodicRetries() {
        var clock = new MutableTicker();
        var limiter = new LoginAttemptLimiter(clock);
        var account = "ordinary";
        for (int i = 0; i < LoginAttemptLimiter.ACCOUNT_FAILURE_THRESHOLD; i++) {
            var source = "192.0.2." + (i + 1);
            assertTrue(limiter.allow(source, account));
            limiter.recordFailure(source, account);
        }
        assertFalse(limiter.allow("192.0.2.20", account));
        assertTrue(limiter.allow("192.0.2.20", "different"));
        clock.advance(LoginAttemptLimiter.ACCOUNT_RETRY_INTERVAL);
        assertTrue(limiter.allow("192.0.2.20", account));
        assertFalse(limiter.allow("192.0.2.21", account));
        limiter.recordSuccess(account);
        assertTrue(limiter.allow("192.0.2.21", account));
    }

    @Test
    void sourceLimitAlsoBoundsRegistrationWork() {
        var limiter = new LoginAttemptLimiter(new MutableTicker());
        var source = "192.0.2.12";
        for (int i = 0; i < LoginAttemptLimiter.MAX_SOURCE_FAILURES; i++) {
            limiter.recordSourceAttempt(source);
        }
        assertFalse(limiter.allow(source, "existing"));
    }

    /**
     * Supplies deterministic cache and retry timing.
     *
     * @author lare96
     */
    private static final class MutableTicker extends Ticker {
        private long nanos;

        @Override
        public long read() {
            return nanos;
        }

        private void advance(Duration elapsed) {
            nanos += elapsed.toNanos();
        }
    }
}
