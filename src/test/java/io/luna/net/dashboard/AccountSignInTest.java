package io.luna.net.dashboard;

import io.luna.Luna;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.game.model.mob.PlayerRights;
import io.luna.net.dashboard.DashboardFixture.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

import static io.luna.net.dashboard.DashboardFixture.TOKEN;
import static io.luna.net.dashboard.DashboardFixture.login;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests signing in to the dashboard with a game account, over stubbed saves.
 *
 * @author cbartram
 */
final class AccountSignInTest {

    private static final String PASSWORD = "secret";

    private static final String REFUSAL = "{\"error\":\"Invalid credentials.\"}";

    private final DashboardFixture dashboard = new DashboardFixture();

    private Answer signIn(String username, String password) {
        return signInFrom("10.0.0.1", username, password);
    }

    private Answer signInFrom(String address, String username, String password) {
        return dashboard.connect(address).post("/api/login", login(username, password));
    }

    private static void assertRefused(Answer answer, String why) {
        assertEquals(401, answer.status(), why);
        assertEquals(REFUSAL, answer.body(), why);
        assertEquals(Set.of("cache-control", "connection", "content-length", "content-type", "www-authenticate",
                "x-content-type-options"), answer.headers().names().stream().map(String::toLowerCase)
                .collect(Collectors.toSet()), why);
        assertEquals("Bearer", answer.headers().get("WWW-Authenticate"), why);
    }

    @ParameterizedTest
    @EnumSource(value = PlayerRights.class, names = {"ADMINISTRATOR", "DEVELOPER"})
    void adminSignsIn(PlayerRights rights) {
        dashboard.save("the_admin", PASSWORD, rights);

        Answer answer = signIn("the_admin", PASSWORD);

        assertEquals(200, answer.status());
        Answer me = dashboard.connect().get("/api/me", "Cookie", answer.cookie());
        assertEquals(answer.body(), me.body());
        assertEquals("account", me.json().get("signedInWith").getAsString());
        assertEquals("the_admin", me.json().get("username").getAsString());
        assertEquals(dashboard.now.plus(MemorySessions.LIFETIME).toEpochMilli(), me.json().get("expires").getAsLong());
        assertEquals(200, dashboard.connect().post("/api/logout", "", "Cookie", answer.cookie()).status());
        assertEquals(401, dashboard.connect().get("/api/me", "Cookie", answer.cookie()).status());
    }

    @Test
    void nameAndPasswordAreReadAsTheGameReadsThem() {
        dashboard.save("the_admin", PASSWORD, PlayerRights.ADMINISTRATOR);

        Answer answer = signIn(" The Admin ", " SECRET ");

        assertEquals(200, answer.status());
        assertEquals("the_admin", answer.json().get("username").getAsString());
    }

    @Test
    void everybodyElseIsRefusedInTheSameWay() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        dashboard.save("player", PASSWORD, PlayerRights.PLAYER);
        dashboard.save("moderator", PASSWORD, PlayerRights.MODERATOR);
        dashboard.save("no_rights", PASSWORD, null);
        dashboard.save("banned", PASSWORD, PlayerRights.ADMINISTRATOR).unbanInstant = Instant.now().plusSeconds(3600);
        dashboard.save("bot", PASSWORD, PlayerRights.DEVELOPER);
        dashboard.botNames.add("bot");
        dashboard.save("saved_bot", PASSWORD, PlayerRights.DEVELOPER).isBot = true;
        dashboard.save("no_hash", PASSWORD, PlayerRights.DEVELOPER).password = "password";
        dashboard.save("no_password", PASSWORD, PlayerRights.DEVELOPER).password = null;

        Map<String, String> attempts = Map.ofEntries(
                Map.entry("player", PASSWORD), Map.entry("moderator", PASSWORD), Map.entry("no_rights", PASSWORD),
                Map.entry("banned", PASSWORD), Map.entry("bot", PASSWORD), Map.entry("saved_bot", PASSWORD),
                Map.entry("no_hash", "password"), Map.entry("no_password", ""), Map.entry("admin", "wrong"),
                Map.entry("nobody", PASSWORD), Map.entry("", PASSWORD), Map.entry("../admin", PASSWORD),
                Map.entry("a name that is too long", PASSWORD));
        int address = 1;
        for (var attempt : attempts.entrySet()) {
            // From a new address each, so that nobody has to wait.
            assertRefused(signInFrom("10.0.9." + address++, attempt.getKey(), attempt.getValue()), attempt.getKey());
        }
        assertFalse(dashboard.savesRead.contains("bot"));
        assertEquals(200, signIn("admin", PASSWORD).status());
    }

    @Test
    void banThatEndedNoLongerRefuses() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR).unbanInstant = Instant.now().minusSeconds(1);
        assertEquals(200, signIn("admin", PASSWORD).status());
    }

    @Test
    void whatTheGameGrantsAtLoginDoesNotCount() {
        String developer = Luna.settings().game().developerUsernames().getFirst();
        dashboard.save(developer, PASSWORD, PlayerRights.PLAYER);
        dashboard.save("tester", PASSWORD, PlayerRights.PLAYER);
        assertTrue(Luna.settings().game().betaMode());
        assertEquals(PlayerRights.DEVELOPER, PlayerRights.forLogin(developer, PlayerRights.PLAYER, false, false));
        assertEquals(PlayerRights.DEVELOPER, PlayerRights.forLogin("newcomer", null, true, true));

        assertRefused(signIn(developer, PASSWORD), "named in game.developer_usernames");
        assertRefused(signIn("tester", PASSWORD), "in beta mode");
        assertRefused(signIn("newcomer", PASSWORD), "never saved");
    }

    @Test
    void worldWithoutPasswordsOnlyTakesTheToken() {
        var open = new DashboardFixture("{\"enabled\": true, \"token\": \"" + TOKEN + "\"}", PasswordStrength.NONE);
        open.save("admin", PASSWORD, PlayerRights.DEVELOPER);
        var browser = open.connect();

        assertEquals("{\"account\":false,\"token\":true}", browser.get("/api/login").body());
        Answer answer = browser.post("/api/login", login("admin", PASSWORD));
        assertEquals(401, answer.status());
        assertNull(answer.headers().get("Set-Cookie"));
        assertTrue(open.savesRead.isEmpty());
        assertFalse(open.accounts.admits("admin", PASSWORD));
        assertEquals(200, browser.post("/api/login", login(TOKEN)).status());
    }

    @Test
    void tokenCanBeTurnedOff() {
        var accountsOnly = new DashboardFixture("{\"enabled\": true, \"token_login\": false, \"token\": \"" + TOKEN
                + "\"}", PasswordStrength.LOW);
        accountsOnly.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        var browser = accountsOnly.connect();

        assertEquals("{\"account\":true,\"token\":false}", browser.get("/api/login").body());
        assertEquals(401, browser.post("/api/login", login(TOKEN)).status());
        assertEquals(401, browser.get("/api/me", "Authorization", "Bearer " + TOKEN).status());
        assertEquals(200, browser.post("/api/login", login("admin", PASSWORD)).status());
    }

    @Test
    void bothWaysToSignInAreOnByDefault() {
        assertEquals("{\"account\":true,\"token\":true}", dashboard.connect().get("/api/login").body());
    }

    @Test
    void addressWithRepeatedFailuresHasToWait() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        for (int i = 1; i < SignInThrottle.FREE_FAILURES; i++) {
            assertRefused(signIn("guess" + i, PASSWORD), "guess " + i);
        }
        assertEquals(401, dashboard.connect().post("/api/login", login("f".repeat(32))).status());
        int read = dashboard.savesRead.size();

        Answer waiting = signIn("admin", PASSWORD);
        assertEquals(429, waiting.status());
        assertEquals("1", waiting.headers().get("Retry-After"));
        assertEquals(429, dashboard.connect().post("/api/login", login(TOKEN)).status());
        assertEquals(read, dashboard.savesRead.size());
        assertEquals(200, signInFrom("10.0.0.2", "admin", PASSWORD).status());

        dashboard.now = dashboard.now.plusSeconds(1);
        assertEquals(200, signIn("admin", PASSWORD).status());
        assertRefused(signIn("admin", "wrong"), "the success was not forgotten");
        assertEquals(200, signIn("admin", PASSWORD).status());
    }

    @Test
    void accountWithRepeatedFailuresHasToWaitAtEveryAddress() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        dashboard.save("other", PASSWORD, PlayerRights.ADMINISTRATOR);
        for (String username : new String[]{"admin", "nobody"}) {
            for (int i = 0; i < SignInThrottle.FREE_FAILURES; i++) {
                assertRefused(signInFrom("10.0.1." + i, username, "wrong"), username);
            }
            dashboard.now = dashboard.now.plusMillis(1);
            Answer waiting = signInFrom("10.0.2.1", username.toUpperCase(), PASSWORD);
            assertEquals(429, waiting.status(), username);
            assertEquals("1", waiting.headers().get("Retry-After"), username);
        }
        assertEquals(200, signInFrom("10.0.2.1", "other", PASSWORD).status());
        assertEquals(200, dashboard.connect("10.0.2.1").post("/api/login", login(TOKEN)).status());

        dashboard.now = dashboard.now.plus(Duration.ofSeconds(1));
        assertEquals(200, signInFrom("10.0.2.1", "admin", PASSWORD).status());
    }

    @Test
    void guessesSentAtOnceAreStillCounted() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        Queue<Runnable> waiting = new ArrayDeque<>();
        dashboard.accountWorker = waiting::add;
        List<DashboardFixture.Connection> guessers = new ArrayList<>();
        for (int i = 0; i <= SignInThrottle.FREE_FAILURES; i++) {
            var guesser = dashboard.connect("10.0.3." + i);
            assertNull(guesser.post("/api/login", login("admin", "wrong")));
            guessers.add(guesser);
        }

        waiting.forEach(Runnable::run);

        List<Integer> statuses = guessers.stream().map(guesser -> {
            guesser.server.runPendingTasks();
            return guesser.answer().status();
        }).toList();
        assertEquals(List.of(401, 401, 401, 401, 401, 429), statuses);
    }

    @Test
    void unreadableSaveIsNotAFailedGuess() {
        dashboard.save("admin", PASSWORD, PlayerRights.ADMINISTRATOR);
        dashboard.saveFailure = new IllegalStateException("The disk is gone.");
        for (int i = 0; i <= SignInThrottle.FREE_FAILURES; i++) {
            Answer answer = signIn("admin", PASSWORD);
            assertEquals(503, answer.status());
            assertFalse(answer.body().contains("disk"), answer.body());
        }
        dashboard.saveFailure = null;
        assertEquals(200, signIn("admin", PASSWORD).status());
    }

    @Test
    void tooManyWaitingSignInsAreTurnedAway() {
        dashboard.accountWorker = task -> {
            throw new RejectedExecutionException();
        };
        var browser = dashboard.connect();
        assertEquals(503, browser.post("/api/login", login("admin", PASSWORD)).status());
        assertEquals(200, browser.get("/api/health").status());
    }
}
