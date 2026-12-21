package io.luna;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.net.websocket.WebSocketSettings;
import io.luna.util.GsonUtils;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the environment variable overrides applied on top of {@code luna.jsonc}.
 *
 * @author cbartram
 */
final class LunaSettingsLoaderTest {

    private static final Path SETTINGS_FILE = Path.of("data", "luna.jsonc");

    @Test
    void variablesReplaceValuesFromTheFile() throws IOException {
        var result = LunaSettingsLoader.load(SETTINGS_FILE, Map.of(
                "LUNA_GAME_PORT", "43600",
                "LUNA_GAME_CONNECTION_LIMIT", "50",
                "LUNA_GAME_RUNTIME_MODE", "production",
                "LUNA_GAME_EXPERIENCE_MULTIPLIER", "2.5",
                "LUNA_GAME_DEVELOPER_USERNAMES", "alice, bob",
                "LUNA_GAME_WEBSOCKET_ENABLED", "TRUE",
                "LUNA_GAME_WEBSOCKET_ALLOWED_ORIGINS", "[\"https://play.example.com\"]",
                "LUNA_BOTS_BASE_ONLINE_COUNT", "25",
                "LUNA_BOTS_EXPERIENCE_MULTIPLIER", "1.5"));
        var game = result.settings().game();
        assertEquals(43600, game.port());
        assertEquals(50, game.connectionLimit());
        assertEquals(LunaRuntime.PRODUCTION, game.runtimeMode());
        assertEquals(2.5, game.experienceMultiplier());
        assertEquals(List.of("alice", "bob"), game.developerUsernames());
        assertTrue(game.webSocket().enabled());
        assertEquals(List.of("https://play.example.com"), game.webSocket().allowedOrigins());
        assertEquals(25, result.settings().bots().baseOnlineCount());
        assertEquals(1.5, result.settings().bots().experienceMultiplier());
        assertEquals(9, result.applied().size());
        assertTrue(result.unmatched().isEmpty());
    }

    @Test
    void withoutVariablesTheFileIsReadAsIs() throws IOException {
        var result = LunaSettingsLoader.load(SETTINGS_FILE, Map.of());
        assertEquals(43594, result.settings().game().port());
        assertEquals("127.0.0.1", result.settings().game().bindAddress());
        assertEquals("127.0.0.1", result.settings().game().webSocket().bindAddress());
        assertEquals(13.0, result.settings().bots().experienceMultiplier());
        assertTrue(result.applied().isEmpty());
    }

    @Test
    void dashboardIsOffUntilItsVariablesAreSet() throws IOException {
        var shipped = LunaSettingsLoader.load(SETTINGS_FILE, Map.of()).settings().dashboard();
        assertFalse(shipped.enabled());
        assertEquals("127.0.0.1", shipped.bindAddress());
        assertEquals(43596, shipped.port());

        String token = "0123456789abcdef0123456789abcdef";
        var result = LunaSettingsLoader.load(SETTINGS_FILE, Map.of(
                "LUNA_DASHBOARD_ENABLED", "true",
                "LUNA_DASHBOARD_BIND_ADDRESS", "0.0.0.0",
                "LUNA_DASHBOARD_PORT", "43700",
                "LUNA_DASHBOARD_TOKEN", token));
        var dashboard = result.settings().dashboard();
        assertTrue(dashboard.enabled());
        assertEquals("0.0.0.0", dashboard.bindAddress());
        assertEquals(43700, dashboard.port());
        dashboard.validate(43594, new WebSocketSettings(), PasswordStrength.DEFAULT);
        assertEquals(4, result.applied().size());
        assertFalse(result.toString().contains(token));
    }

    @Test
    void shippedFileHoldsNoDashboardToken() throws IOException {
        var root = parse(Files.readString(SETTINGS_FILE));
        assertEquals("", root.getAsJsonObject("dashboard").get("token").getAsString());
    }

    @Test
    void dashboardIsOffWithoutItsSection() {
        assertFalse(GsonUtils.GSON.fromJson("{}", LunaSettings.class).dashboard().enabled());
    }

    @Test
    void withoutVariablesTheResultMatchesReadingTheFileDirectly() throws IOException {
        var direct = GsonUtils.readAsType(SETTINGS_FILE, LunaSettings.class);
        var loaded = LunaSettingsLoader.load(SETTINGS_FILE, Map.of()).settings();
        assertEquals(GsonUtils.GSON.toJson(direct), GsonUtils.GSON.toJson(loaded));
    }

    @Test
    void nestedSettingsWithTheSameKeyStaySeparate() {
        var root = parse("{\"game\": {\"bind_address\": \"127.0.0.1\", \"websocket\": {\"bind_address\": \"127.0.0.1\"}}}");
        apply(root, Map.of("LUNA_GAME_WEBSOCKET_BIND_ADDRESS", "0.0.0.0"));
        assertEquals("127.0.0.1", root.getAsJsonObject("game").get("bind_address").getAsString());
        assertEquals("0.0.0.0",
                root.getAsJsonObject("game").getAsJsonObject("websocket").get("bind_address").getAsString());
    }

    @Test
    void settingsMissingFromTheFileCanBeSet() {
        var root = parse("{\"game\": {\"port\": 43594}}");
        apply(root, Map.of("LUNA_BOTS_NEW_ACCOUNT_RUNE_RUNNING_CHANCE", "0.5", "LUNA_GAME_STARTING_POSITION_Z", "1"));
        assertEquals(0.5, root.getAsJsonObject("bots").get("new_account_rune_running_chance").getAsDouble());
        assertEquals(1, root.getAsJsonObject("game").getAsJsonObject("starting_position").get("z").getAsInt());
    }

    @Test
    void listsTakeCommasOrJson() {
        var root = new JsonObject();
        apply(root, Map.of("LUNA_LOGGING_ACTIVE_FILE_LOGS", "chat,,Commands ", "LUNA_GAME_DEVELOPER_USERNAMES", "[]"));
        JsonArray logs = root.getAsJsonObject("logging").getAsJsonArray("active_file_logs");
        assertEquals(List.of("CHAT", "COMMANDS"), logs.asList().stream().map(JsonElement::getAsString).toList());
        assertTrue(root.getAsJsonObject("game").getAsJsonArray("developer_usernames").isEmpty());
    }

    @Test
    void emptyVariablesAreIgnored() {
        var root = parse("{\"game\": {\"bind_address\": \"0.0.0.0\", \"port\": 43594}}");
        var applied = LunaSettingsLoader.apply(root,
                Map.of("LUNA_GAME_BIND_ADDRESS", "", "LUNA_GAME_PORT", "  "), new ArrayList<>());
        assertTrue(applied.isEmpty());
        assertEquals("0.0.0.0", root.getAsJsonObject("game").get("bind_address").getAsString());
        assertEquals(43594, root.getAsJsonObject("game").get("port").getAsInt());
    }

    @Test
    void textIsKeptExactly() {
        var root = new JsonObject();
        apply(root, Map.of("LUNA_DATABASE_PASSWORD", " secret with spaces "));
        assertEquals(" secret with spaces ", root.getAsJsonObject("database").get("password").getAsString());
    }

    @Test
    void invalidValuesNameTheVariable() {
        var number = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_GAME_PORT", "abc")));
        assertTrue(number.getMessage().startsWith("LUNA_GAME_PORT must be a number"));
        var fraction = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_GAME_PORT", "43594.5")));
        assertTrue(fraction.getMessage().startsWith("LUNA_GAME_PORT must be a whole number"));
        var overflow = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_GAME_PORT", "99999999999")));
        assertTrue(overflow.getMessage().startsWith("LUNA_GAME_PORT must be a whole number"));
        var bool = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_QUESTS_GATED", "yes")));
        assertTrue(bool.getMessage().startsWith("LUNA_QUESTS_GATED must be true or false"));
        var constant = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_GAME_RUNTIME_MODE", "staging")));
        assertTrue(constant.getMessage().startsWith("LUNA_GAME_RUNTIME_MODE must be one of DEVELOPMENT"));
        var listConstant = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_LOGGING_ACTIVE_FILE_LOGS", "chat,nope")));
        assertTrue(listConstant.getMessage().startsWith("LUNA_LOGGING_ACTIVE_FILE_LOGS must be a list of"));
        var list = assertThrows(IllegalArgumentException.class,
                () -> apply(new JsonObject(), Map.of("LUNA_GAME_DEVELOPER_USERNAMES", "[\"alice\"")));
        assertTrue(list.getMessage().startsWith("LUNA_GAME_DEVELOPER_USERNAMES must be a JSON array"));
    }

    @Test
    void onlyVariablesUnderASettingsSectionAreReportedAsUnmatched() {
        var unmatched = new ArrayList<String>();
        var applied = LunaSettingsLoader.apply(new JsonObject(), Map.of(
                "LUNA_BOTS_BASE_ONLINE_CNT", "5",
                "LUNA_BANK_PIN_KEY_FILE", "/keys/bank-pin.key",
                "PATH", "/usr/bin"), unmatched);
        assertTrue(applied.isEmpty());
        assertEquals(List.of("LUNA_BOTS_BASE_ONLINE_CNT"), unmatched);
    }

    @Test
    void everySettingHasItsOwnName() {
        assertTrue(LunaSettingsLoader.settings().ambiguous().isEmpty(),
                () -> "Settings sharing a variable name: " + LunaSettingsLoader.settings().ambiguous());
    }

    @Test
    void everyValueInTheShippedFileHasAVariable() throws IOException {
        var names = LunaSettingsLoader.settings().byName().keySet();
        var missing = new ArrayList<String>();
        collectLeaves(JsonParser.parseString(Files.readString(SETTINGS_FILE)).getAsJsonObject(),
                new ArrayList<>(), names, missing);
        assertTrue(missing.isEmpty(), () -> "No variable for: " + missing);
    }

    private static void collectLeaves(JsonObject object, List<String> path, Set<String> names,
                                      List<String> missing) {
        for (var entry : object.entrySet()) {
            var childPath = new ArrayList<>(path);
            childPath.add(entry.getKey());
            if (entry.getValue().isJsonObject()) {
                collectLeaves(entry.getValue().getAsJsonObject(), childPath, names, missing);
            } else if (!names.contains(LunaSettingsLoader.variableName(childPath))) {
                missing.add(String.join(".", childPath));
            }
        }
    }

    private static JsonObject parse(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static void apply(JsonObject root, Map<String, String> environment) {
        LunaSettingsLoader.apply(root, environment, new ArrayList<>());
    }
}
