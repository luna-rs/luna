package io.luna.net.dashboard;

import api.bot.webwalk.model.EdgeType;
import engine.bot.dashboard.BankEntryKind;
import engine.bot.dashboard.BotNewsKind;
import engine.bot.dashboard.DashboardMapBand;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.BotLogManager;
import io.luna.game.model.mob.bot.brain.BotActivity;
import io.luna.game.model.mob.bot.memory.BotGoalsMemory;
import io.luna.game.model.mob.bot.memory.BotOutlookMemory;
import io.luna.game.model.mob.bot.memory.BotPeopleMemory;
import io.luna.game.model.mob.bot.memory.BotPlacesMemory;
import io.luna.game.model.mob.bot.memory.BotSelfMemory;
import io.luna.net.dashboard.DashboardFixture.Answer;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.luna.net.dashboard.DashboardFixture.TOKEN;
import static io.luna.net.dashboard.DashboardFixture.login;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the dashboard's routes, sign in and static files over HTTP.
 *
 * @author cbartram
 */
final class DashboardHttpTest {

    private static final String WRONG_TOKEN = "f".repeat(32);

    private final DashboardFixture dashboard = new DashboardFixture();

    @Test
    void healthAnswersWithoutSigningIn() {
        Answer answer = dashboard.connect().get("/api/health");
        assertEquals(200, answer.status());
        assertEquals("{\"ok\":true}", answer.body());
        assertEquals("application/json", answer.headers().get("Content-Type"));
        assertEquals("no-store", answer.headers().get("Cache-Control"));
    }

    @Test
    void sessionLastsFromSigningInToSigningOut() {
        var browser = dashboard.connect();
        assertEquals(401, browser.get("/api/me").status());

        Answer login = browser.post("/api/login", login(TOKEN));
        assertEquals(200, login.status());
        Answer me = browser.get("/api/me", "Cookie", login.cookie());
        assertEquals(200, me.status());
        assertEquals("token", me.json().get("signedInWith").getAsString());
        assertEquals(dashboard.now.plus(MemorySessions.LIFETIME).toEpochMilli(), me.json().get("expires").getAsLong());

        Answer logout = browser.post("/api/logout", "", "Cookie", login.cookie());
        assertEquals(200, logout.status());
        assertTrue(logout.headers().get("Set-Cookie").contains("Max-Age=0"));
        assertEquals(401, browser.get("/api/me", "Cookie", login.cookie()).status());
    }

    @Test
    void sessionCookieIsKeptFromScriptsAndOtherSites() {
        var browser = dashboard.connect();
        String plain = browser.post("/api/login", login(TOKEN)).headers().get("Set-Cookie");
        assertTrue(plain.contains("HTTPOnly"), plain);
        assertTrue(plain.contains("SameSite=Strict"), plain);
        assertTrue(plain.contains("Path=/"), plain);
        assertTrue(plain.contains("Max-Age=43200"), plain);
        assertFalse(plain.contains("Secure"), plain);

        for (String[] https : new String[][]{{"X-Forwarded-Proto", "https"}, {"Origin", "https://luna.example"}}) {
            String secure = browser.post("/api/login", login(TOKEN), https).headers().get("Set-Cookie");
            assertTrue(secure.contains("Secure"), secure);
        }
    }

    @Test
    void everySignInGetsItsOwnSession() {
        String first = dashboard.signIn();
        String second = dashboard.signIn();
        assertNotEquals(first, second);

        dashboard.connect().post("/api/logout", "", "Cookie", first);

        assertEquals(200, dashboard.connect().get("/api/me", "Cookie", second).status());
    }

    @Test
    void sessionExpires() {
        String cookie = dashboard.signIn();
        dashboard.now = dashboard.now.plus(MemorySessions.LIFETIME).minusSeconds(1);
        assertEquals(200, dashboard.connect().get("/api/me", "Cookie", cookie).status());

        dashboard.now = dashboard.now.plusSeconds(1);

        assertEquals(401, dashboard.connect().get("/api/me", "Cookie", cookie).status());
    }

    @Test
    void wrongTokenDoesNotSignIn() {
        Answer answer = dashboard.connect().post("/api/login", login(WRONG_TOKEN));
        assertEquals(401, answer.status());
        assertNull(answer.headers().get("Set-Cookie"));
        assertEquals(401, dashboard.connect().get("/api/me", "Cookie", "luna_dashboard=" + WRONG_TOKEN).status());
        assertEquals(401, dashboard.connect().get("/api/me", "Cookie", "luna_dashboard=").status());
    }

    @Test
    void scriptsSendTheTokenItself() {
        var script = dashboard.connect();
        Answer me = script.get("/api/me", "Authorization", "Bearer " + TOKEN);
        assertEquals(200, me.status());
        assertEquals("{\"signedInWith\":\"bearer\"}", me.body());
        assertEquals(401, script.get("/api/me", "Authorization", "Bearer " + WRONG_TOKEN).status());
        assertEquals(401, script.get("/api/me", "Authorization", "Basic " + TOKEN).status());
    }

    @Test
    void malformedSignInIsRefused() {
        for (String body : new String[]{"", "token", "[]", "{}", "{\"token\": 5}", "{\"token\": null}", "{\"token\":",
                "{\"username\": \"admin\"}", "{\"password\": \"secret\"}", "{\"username\": \"admin\", \"password\": 5}"}) {
            assertEquals(400, dashboard.connect().post("/api/login", body).status(), body);
        }
    }

    @Test
    void repeatedWrongTokensHaveToWait() {
        var guesser = dashboard.connect("10.0.0.2");
        for (int i = 1; i < SignInThrottle.FREE_FAILURES; i++) {
            assertEquals(401, guesser.post("/api/login", login(WRONG_TOKEN)).status());
        }
        assertEquals(401, guesser.get("/api/me", "Authorization", "Bearer " + WRONG_TOKEN).status());

        Answer refused = guesser.post("/api/login", login(TOKEN));
        assertEquals(429, refused.status());
        assertEquals("1", refused.headers().get("Retry-After"));
        assertEquals(429, guesser.get("/api/me", "Authorization", "Bearer " + TOKEN).status());
        assertEquals(200, dashboard.connect("10.0.0.3").post("/api/login", login(TOKEN)).status());

        dashboard.now = dashboard.now.plusSeconds(1);
        assertEquals(401, guesser.post("/api/login", login(WRONG_TOKEN)).status());
        assertEquals("2", guesser.post("/api/login", login(TOKEN)).headers().get("Retry-After"));

        dashboard.now = dashboard.now.plusSeconds(2);
        assertEquals(200, guesser.post("/api/login", login(TOKEN)).status());
        assertEquals(401, guesser.post("/api/login", login(WRONG_TOKEN)).status());
        assertEquals(200, guesser.post("/api/login", login(TOKEN)).status());
    }

    @Test
    void waitStopsGrowing() {
        var guesser = dashboard.connect();
        long longest = SignInThrottle.LONGEST_WAIT.toSeconds();
        for (int i = 0; i < 80; i++) {
            guesser.post("/api/login", login(WRONG_TOKEN));
            dashboard.now = dashboard.now.plusSeconds(longest);
        }
        assertEquals(401, guesser.post("/api/login", login(WRONG_TOKEN)).status());
        assertEquals(longest, Long.parseLong(guesser.post("/api/login", login(TOKEN)).headers().get("Retry-After")));

        dashboard.now = dashboard.now.plus(SignInThrottle.MEMORY).plus(Duration.ofSeconds(1));
        assertEquals(401, guesser.post("/api/login", login(WRONG_TOKEN)).status());
        assertEquals(200, guesser.post("/api/login", login(TOKEN)).status());
    }

    @Test
    void waitingAddressKeepsItsSession() {
        String cookie = dashboard.signIn();
        var browser = dashboard.connect();
        for (int i = 0; i < SignInThrottle.FREE_FAILURES; i++) {
            browser.post("/api/login", login(WRONG_TOKEN));
        }
        assertEquals(429, browser.post("/api/login", login(TOKEN)).status());
        assertEquals(200, browser.get("/api/me", "Cookie", cookie).status());
    }

    @Test
    void unknownPathsAndMethodsAreRefused() {
        var browser = dashboard.connect();
        assertEquals(404, browser.get("/api/nothing").status());
        assertEquals(404, browser.get("/api/").status());
        assertEquals(404, browser.get("/nothing.html").status());

        Answer login = browser.send(HttpMethod.DELETE, "/api/login", "");
        assertEquals(405, login.status());
        assertEquals("GET, POST", login.headers().get("Allow"));
        Answer health = browser.send(HttpMethod.DELETE, "/api/health", "");
        assertEquals(405, health.status());
        assertEquals("GET", health.headers().get("Allow"));
        assertEquals(405, browser.post("/index.html", "").status());
    }

    @Test
    void pagesComeWithTheirContentType() {
        var browser = dashboard.connect();
        Answer index = browser.get("/");
        assertEquals(200, index.status());
        assertEquals("text/html; charset=utf-8", index.headers().get("Content-Type"));
        assertEquals("nosniff", index.headers().get("X-Content-Type-Options"));
        assertNotNull(index.headers().get("Content-Security-Policy"));
        assertTrue(index.body().contains("id=\"account-sign-in\""));
        assertTrue(index.body().contains("id=\"token-sign-in\""));
        assertEquals(index.body(), browser.get("/index.html?from=bookmark").body());
        assertEquals("text/javascript; charset=utf-8", browser.get("/app.js").headers().get("Content-Type"));
        assertEquals("text/css; charset=utf-8", browser.get("/style.css").headers().get("Content-Type"));
        assertEquals("image/svg+xml", browser.get("/favicon.svg").headers().get("Content-Type"));
    }

    @Test
    void everyActivityHasAMark() {
        String marks = dashboard.connect().get("/marks.js").body();
        // The fields are read without initializing the enum, which would need a world.
        for (Field field : BotActivity.class.getFields()) {
            if (field.isEnumConstant()) {
                assertTrue(marks.contains("  " + field.getName() + ": {"), field.getName());
            }
        }
    }

    @Test
    void mapsKnowEveryBand() {
        String page = dashboard.connect().get("/atlas.js").body();
        for (DashboardMapBand band : DashboardMapBand.values()) {
            assertTrue(page.contains("name: '" + band.name() + "'"), band.name());
        }
    }

    /**
     * The sheet with the icons has them by skill id, so the order counts as well.
     */
    @Test
    void iconsAreInTheOrderOfTheSkills() {
        String page = dashboard.connect().get("/icons.js").body();
        String list = page.substring(page.indexOf("SKILLS = ["), page.indexOf("];"));
        List<String> names = Pattern.compile("'(\\w+)'").matcher(list).results().map(name -> name.group(1)).toList();
        assertEquals(Skill.NAMES, names);
    }

    /**
     * The order is that of interface 3917 in the game cache, from left to right and top to bottom.
     */
    @Test
    void skillGridIsLaidOutLikeTheSkillsTab() {
        String page = dashboard.connect().get("/stats.js").body();
        String tab = page.substring(page.indexOf("TAB = ["), page.indexOf("].map("));
        List<String> names = Pattern.compile("'(\\w+)'").matcher(tab).results().map(name -> name.group(1)).toList();
        assertEquals(Stream.of(0, 3, 14, 2, 16, 13, 1, 15, 10, 4, 17, 7, 5, 12, 11, 6, 9, 8, 20, 18, 19)
                .map(Skill::getName).toList(), names);
    }

    @Test
    void pagesKnowEveryNameTheyLookUp() {
        Map<String, Enum<?>[]> namesByPage = Map.of(
                "/feed.js", BotNewsKind.values(),
                "/route.js", EdgeType.values(),
                "/items.js", BankEntryKind.values(),
                "/behavior.js", Stream.of(BotGoalsMemory.Kind.values(), BotLogManager.CommunicationType.values())
                        .flatMap(Arrays::stream).toArray(Enum<?>[]::new),
                "/journal.js", Stream.of(BotOutlookMemory.Event.values(), BotOutlookMemory.Run.values(),
                        BotPeopleMemory.Event.values(), BotPlacesMemory.Resource.values(),
                        BotSelfMemory.Moment.values(), BotSelfMemory.Count.values())
                        .flatMap(Arrays::stream).toArray(Enum<?>[]::new));
        namesByPage.forEach((path, names) -> {
            String page = dashboard.connect().get(path).body();
            for (Enum<?> name : names) {
                assertTrue(Pattern.compile("\\b" + name.name() + ": ").matcher(page).find(), path + " " + name);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"/../io/luna/Luna.class", "/../log4j2.json", "/%2e%2e/log4j2.json", "/%2E%2E%2Flog4j2.json",
            "/..%5clog4j2.json", "/%252e%252e/log4j2.json", "/./index.html", "//index.html", "/app.js/",
            "/app.js%00.html", "/.hidden.html", "/C:/Windows/win.html", "/api", "/%zz", "/index.html/../app.js"})
    void pathsThatLeaveTheFolderAreRefused(String path) {
        int status = dashboard.connect().get(path).status();
        assertTrue(status == 404 || status == 400, path + " gave " + status);
    }

    @Test
    void largeBodyIsRefused() {
        String body = login("x".repeat(DashboardChannelInitializer.MAXIMUM_BODY_LENGTH));
        assertEquals(413, dashboard.connect().post("/api/login", body).status());
    }

    @Test
    void connectionIsReusedUntilTheBrowserEndsIt() {
        var browser = dashboard.connect();
        assertEquals("keep-alive", browser.get("/api/health").headers().get("Connection"));
        assertTrue(browser.server.isOpen());

        assertEquals("close", browser.get("/api/health", "Connection", "close").headers().get("Connection"));
        assertFalse(browser.server.isOpen());
    }

    @Test
    void garbageEndsTheConnection() {
        var browser = dashboard.connect();
        browser.server.writeInbound(Unpooled.copiedBuffer("\u0001garbage\r\n\r\n".getBytes()));
        assertFalse(browser.server.isOpen());
    }

    @Test
    void sessionIdStaysOutOfLogs() {
        DashboardSession session = new MemorySessions(dashboard.clock).create(SignInMethod.TOKEN, null);
        assertFalse(session.toString().contains(session.id()));
    }
}
