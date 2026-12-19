package io.luna.net.dashboard;

import io.luna.game.GameSettings.PasswordStrength;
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
                () -> settings(json).validate(GAME_PORT, webSocket(true), PasswordStrength.DEFAULT)).getMessage();
    }

    @Test
    void disabledDashboardIsNeverRefused() {
        var defaults = new DashboardSettings();
        assertFalse(defaults.enabled());
        assertDoesNotThrow(() -> defaults.validate(GAME_PORT, webSocket(true), PasswordStrength.DEFAULT));
        assertDoesNotThrow(() -> settings("{\"port\": 43594}").validate(GAME_PORT, webSocket(true), PasswordStrength.DEFAULT));
    }

    @Test
    void enabledDashboardNeedsOnlyAToken() {
        assertDoesNotThrow(() -> settings("{\"enabled\": true, \"token\": \"" + TOKEN + "\"}")
                .validate(GAME_PORT, webSocket(true), PasswordStrength.DEFAULT));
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
    void tokenIsOnlyNeededWhileItSignsIn() {
        var withoutToken = settings("{\"enabled\": true, \"token_login\": false}");
        assertFalse(withoutToken.tokenLogin());
        assertDoesNotThrow(() -> withoutToken.validate(GAME_PORT, webSocket(true), PasswordStrength.DEFAULT));
        assertTrue(new DashboardSettings().tokenLogin());
    }

    @Test
    void dashboardThatNobodyCanSignInToIsRefused() {
        var settings = settings("{\"enabled\": true, \"token_login\": false, \"token\": \"" + TOKEN + "\"}");
        String message = assertThrows(IllegalArgumentException.class,
                () -> settings.validate(GAME_PORT, webSocket(true), PasswordStrength.NONE)).getMessage();
        assertTrue(message.contains("dashboard.token_login"), message);
        assertTrue(message.contains("game.password_strength"), message);
    }

    @Test
    void portOfAnotherListenerIsRefused() {
        String start = "{\"enabled\": true, \"token\": \"" + TOKEN + "\", \"port\": ";
        assertTrue(refusal(start + "43594}").contains("game.port"));
        assertTrue(refusal(start + "43595}").contains("game.websocket.port"));
        assertDoesNotThrow(() -> settings(start + "43595}").validate(GAME_PORT, webSocket(false), PasswordStrength.DEFAULT));
        assertTrue(refusal(start + "0}").contains("dashboard.port"));
        assertTrue(refusal(start + "65536}").contains("dashboard.port"));
    }

    @Test
    void hostNameIsRefusedAsBindAddress() {
        assertTrue(refusal("{\"enabled\": true, \"token\": \"" + TOKEN + "\", \"bind_address\": \"localhost\"}")
                .contains("dashboard.bind_address"));
    }
}
