package io.luna.net.dashboard;

import java.util.Optional;

/**
 * Remembers who is signed in to the dashboard. Safe to use from any thread.
 *
 * @author cbartram
 */
interface DashboardSessions {

    /**
     * Starts a session with a new random id.
     *
     * @param method How its owner signed in.
     * @param username The name of their game account, or {@code null} if they signed in with the token.
     */
    DashboardSession create(SignInMethod method, String username);

    /**
     * Finds a session that has not ended or expired.
     */
    Optional<DashboardSession> find(String id);

    /**
     * Ends a session. Does nothing if there is none with this id.
     */
    void end(String id);
}
