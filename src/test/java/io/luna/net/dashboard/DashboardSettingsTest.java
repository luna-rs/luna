package io.luna.net.dashboard;

import io.luna.net.websocket.WebSocketSettings;
import io.luna.util.GsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.luna.net.dashboard.DashboardFixture.TOKEN;
import static io.luna.net.dashboard.DashboardFixture.settings;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests which dashboard settings let the server start.
 *
 * @author cbartram
 */
final class DashboardSettingsTest {

    private static final int GAME_PORT = 43594;

    private static WebSocketSettings webSocket(boolean enabled) {
        return GsonUtils.GSON.fromJson("{\"enabled\": " + enabled + ", \"port\": 43595}", WebSocketSettings.class);
    }

    private static String refusal(String json) {
        return assertThrows(IllegalArgumentException.class,
                () -> settings(json).validate(GAME_PORT, webSocket(true))).getMessage();
    }

    @Test
    void disabledDashboardIsNeverRefused() {
        var defaults = new DashboardSettings();
        assertFalse(defaults.enabled());
        assertDoesNotThrow(() -> defaults.validate(GAME_PORT, webSocket(true)));
        assertDoesNotThrow(() -> settings("{\"port\": 43594}").validate(GAME_PORT, webSocket(true)));
    }

    @Test
    void enabledDashboardNeedsOnlyAToken() {
        assertDoesNotThrow(() -> settings("{\"enabled\": true, \"token\": \"" + TOKEN + "\"}")
                .validate(GAME_PORT, webSocket(true)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0123456789abcdef0123456789abcde", "0123456789abcdef 0123456789abcdef",
            "0123456789abcdef0123456789abcdef\\n", "                                "})
    void weakTokenIsRefusedWithoutRepeatingIt(String token) {
        String message = refusal("{\"enabled\": true, \"token\": \"" + token + "\"}");
        assertTrue(message.contains("LUNA_DASHBOARD_TOKEN"), message);
        assertFalse(message.contains("0123"), message);
    }

    @Test
    void missingTokenIsRefused() {
        assertTrue(refusal("{\"enabled\": true}").contains("dashboard.token"));
        assertTrue(refusal("{\"enabled\": true, \"token\": null}").contains("dashboard.token"));
    }

    @Test
    void portOfAnotherListenerIsRefused() {
        String start = "{\"enabled\": true, \"token\": \"" + TOKEN + "\", \"port\": ";
        assertTrue(refusal(start + "43594}").contains("game.port"));
        assertTrue(refusal(start + "43595}").contains("game.websocket.port"));
        assertDoesNotThrow(() -> settings(start + "43595}").validate(GAME_PORT, webSocket(false)));
        assertTrue(refusal(start + "0}").contains("dashboard.port"));
        assertTrue(refusal(start + "65536}").contains("dashboard.port"));
    }

    @Test
    void hostNameIsRefusedAsBindAddress() {
        assertTrue(refusal("{\"enabled\": true, \"token\": \"" + TOKEN + "\", \"bind_address\": \"localhost\"}")
                .contains("dashboard.bind_address"));
    }
}
