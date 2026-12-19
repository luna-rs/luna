package io.luna.net.dashboard;

import io.luna.game.GameSettings.PasswordStrength;
import io.luna.net.websocket.WebSocketSettings;
import io.netty.util.NetUtil;

/**
 * Configures the optional bot dashboard, a small web server for watching bots.
 * <p>
 * The JSON loader maps these fields to {@code dashboard} using lower-case names with underscores. Missing fields keep
 * the defaults below, and an absent section is disabled. Changes take effect on server restart. The listener speaks
 * plain HTTP, so anything but local use needs a TLS proxy or a private network in front of it.
 *
 * @author cbartram
 */
public final class DashboardSettings {

    /**
     * The shortest token that is accepted.
     */
    static final int MINIMUM_TOKEN_LENGTH = 32;

    /**
     * Whether to bind the dashboard's listener.
     */
    private boolean enabled;

    /**
     * Numeric local interface to bind. Loopback keeps the dashboard reachable from this machine only.
     */
    private String bindAddress = "127.0.0.1";

    /**
     * The dashboard's TCP port, distinct from the game and WebSocket ports.
     */
    private int port = 43596;

    /**
     * The secret that signs an admin in.
     */
    private String token = "";

    /**
     * Whether the token signs anybody in. Without it, only the game accounts of admins do.
     */
    private boolean tokenLogin = true;

    /**
     * Creates disabled defaults for an absent configuration section or JSON fields not explicitly set.
     */
    public DashboardSettings() {
    }

    /**
     * Validates an enabled dashboard. No message holds the token.
     *
     * @param gamePort The port of the desktop game listener.
     * @param webSocket The browser game listener's settings. Its port only clashes while that listener is enabled.
     * @param passwordStrength How the game hashes passwords, which decides whether accounts can sign in.
     * @throws IllegalArgumentException If the dashboard is enabled with settings it cannot run with.
     */
    public void validate(int gamePort, WebSocketSettings webSocket, PasswordStrength passwordStrength) {
        if (!enabled) {
            return;
        }
        if (bindAddress == null || !NetUtil.isValidIpV4Address(bindAddress) && !NetUtil.isValidIpV6Address(bindAddress)) {
            throw new IllegalArgumentException("dashboard.bind_address must be an IP address.");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("dashboard.port must be from 1 to 65535.");
        }
        if (port == gamePort) {
            throw new IllegalArgumentException("dashboard.port and game.port are both " + port
                    + ", they require different ports.");
        }
        if (webSocket.enabled() && port == webSocket.port()) {
            throw new IllegalArgumentException("dashboard.port and game.websocket.port are both " + port
                    + ", they require different ports.");
        }
        if (!tokenLogin) {
            if (passwordStrength == PasswordStrength.NONE) {
                throw new IllegalArgumentException("Nobody could sign in to the dashboard: dashboard.token_login is "
                        + "false, and accounts cannot sign in while game.password_strength is NONE.");
            }
            return;
        }
        // Printable ASCII only, so the token survives an Authorization header and a stray line break is caught here.
        if (token == null || token.length() < MINIMUM_TOKEN_LENGTH || !token.chars().allMatch(it -> it > ' ' && it < 127)) {
            throw new IllegalArgumentException("The dashboard is enabled, so dashboard.token needs at least "
                    + MINIMUM_TOKEN_LENGTH + " characters and no spaces or line breaks. Set LUNA_DASHBOARD_TOKEN, for "
                    + "example to the output of \"openssl rand -hex 32\".");
        }
    }

    /**
     * @return Whether to bind the dashboard's listener on startup.
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * @return The numeric local interface the dashboard listens on.
     */
    public String bindAddress() {
        return bindAddress;
    }

    /**
     * @return The dashboard's port.
     */
    public int port() {
        return port;
    }

    /**
     * @return The secret that signs an admin in. Never log it.
     */
    String token() {
        return token;
    }

    /**
     * @return Whether the token signs anybody in.
     */
    boolean tokenLogin() {
        return tokenLogin;
    }
}
