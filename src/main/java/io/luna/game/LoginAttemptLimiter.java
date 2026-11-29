package io.luna.game;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.time.Duration;

/**
 * Limits password verification across connections by verified source and canonical account.
 * Failure windows expire from the first failure. Rejected requests never extend a window.
 *
 * @author lare96
 */
final class LoginAttemptLimiter {
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(1);
    static final Duration ACCOUNT_RETRY_INTERVAL = Duration.ofSeconds(3);
    static final int MAX_SOURCE_FAILURES = 12;
    static final int ACCOUNT_FAILURE_THRESHOLD = 5;

    private final Ticker ticker;
    private final Cache<String, FailureWindow> sources;
    private final Cache<String, FailureWindow> accounts;

    LoginAttemptLimiter() {
        this(Ticker.systemTicker());
    }

    LoginAttemptLimiter(Ticker ticker) {
        this.ticker = ticker;
        sources = CacheBuilder.newBuilder().maximumSize(16_384)
                .ticker(ticker).expireAfterWrite(FAILURE_WINDOW).build();
        accounts = CacheBuilder.newBuilder().maximumSize(65_536)
                .ticker(ticker).expireAfterWrite(FAILURE_WINDOW).build();
    }

    synchronized boolean allow(String source, String username) {
        FailureWindow sourceWindow = sources.getIfPresent(source);
        if (sourceWindow != null && sourceWindow.failures >= MAX_SOURCE_FAILURES) {
            return false;
        }
        FailureWindow accountWindow = accounts.getIfPresent(username);
        if (accountWindow == null || accountWindow.failures < ACCOUNT_FAILURE_THRESHOLD) {
            return true;
        }

        long now = ticker.read();
        if (now - accountWindow.nextAttempt < 0) {
            return false;
        }
        accountWindow.nextAttempt = now + ACCOUNT_RETRY_INTERVAL.toNanos();
        return true;
    }

    synchronized void recordFailure(String source, String username) {
        recordSourceAttempt(source);
        FailureWindow window = accounts.asMap().computeIfAbsent(username, key -> new FailureWindow());
        if (++window.failures == ACCOUNT_FAILURE_THRESHOLD) {
            window.nextAttempt = ticker.read() + ACCOUNT_RETRY_INTERVAL.toNanos();
        }
    }

    synchronized void recordSourceAttempt(String source) {
        sources.asMap().computeIfAbsent(source, key -> new FailureWindow()).failures++;
    }

    synchronized void recordSuccess(String username) {
        accounts.invalidate(username);
    }

    /**
     * Tracks failures and the next permitted verification within a fixed window.
     *
     * @author lare96
     */
    private static final class FailureWindow {
        private int failures;
        private long nextAttempt;
    }
}
