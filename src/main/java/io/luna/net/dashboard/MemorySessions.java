package io.luna.net.dashboard;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps dashboard sessions in memory, so a server restart signs everybody out.
 *
 * @author cbartram
 */
final class MemorySessions implements DashboardSessions {

    /**
     * How long a session lasts after signing in.
     */
    static final Duration LIFETIME = Duration.ofHours(12);

    /**
     * How many random bytes make up a session id.
     */
    private static final int ID_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    private final Map<String, DashboardSession> sessions = new ConcurrentHashMap<>();

    private final Clock clock;

    /**
     * @param clock Tells when sessions expire.
     */
    MemorySessions(Clock clock) {
        this.clock = clock;
    }

    @Override
    public DashboardSession create(SignInMethod method, String username) {
        Instant now = clock.instant();
        sessions.values().removeIf(session -> expired(session, now));
        byte[] id = new byte[ID_BYTES];
        random.nextBytes(id);
        DashboardSession session = new DashboardSession(Base64.getUrlEncoder().withoutPadding().encodeToString(id),
                method, username, now.plus(LIFETIME));
        sessions.put(session.id(), session);
        return session;
    }

    @Override
    public Optional<DashboardSession> find(String id) {
        return Optional.ofNullable(sessions.get(id)).filter(session -> !expired(session, clock.instant()));
    }

    @Override
    public void end(String id) {
        sessions.remove(id);
    }

    private static boolean expired(DashboardSession session, Instant now) {
        return !now.isBefore(session.expires());
    }
}
