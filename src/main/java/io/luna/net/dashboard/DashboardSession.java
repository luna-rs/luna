package io.luna.net.dashboard;

import java.time.Instant;

/**
 * Somebody who is signed in to the dashboard.
 *
 * @param id The secret the browser holds in its cookie, or {@code null} for a request that carries the token itself.
 * @param method How they signed in.
 * @param username The name of their game account, or {@code null} if they signed in with the token.
 * @param expires When the session ends, or {@code null} without a session.
 * @author cbartram
 */
record DashboardSession(String id, SignInMethod method, String username, Instant expires) {

    /**
     * Leaves the id out, since whoever reads it in a log could take over the session.
     */
    @Override
    public String toString() {
        return "DashboardSession[method=" + method + ", username=" + username + ", expires=" + expires + "]";
    }
}
