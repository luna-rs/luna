package io.luna.net.dashboard;

import api.bot.webwalk.TestCache;
import io.luna.game.cache.Cache;
import io.luna.net.dashboard.DashboardFixture.Answer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the routes that send the icons of items.
 *
 * @author cbartram
 */
final class IconRoutesTest {

    private static Cache cache;

    private final DashboardFixture dashboard = new DashboardFixture();

    private String cookie;

    @BeforeAll
    static void openCache() throws IOException {
        TestCache.INSTANCE.require377();
        cache = new Cache();
        cache.open();
    }

    @AfterAll
    static void closeCache() {
        if (cache != null) {
            cache.close();
        }
    }

    @BeforeEach
    void signIn() {
        cookie = dashboard.signIn();
    }

    private void addRoutes(Cache cache) {
        new IconRoutes(cache, Runnable::run).addTo(dashboard.router);
    }

    private Answer get(String path) {
        return dashboard.connect().get(path, "Cookie", cookie);
    }

    @Test
    void listingTellsHowToAskForAnIcon() {
        addRoutes(cache);
        Answer listing = get("/api/icons");
        assertEquals(200, listing.status());
        assertEquals("no-store", listing.headers().get("Cache-Control"));
        var pile = listing.json().getAsJsonObject("stacks").getAsJsonArray("995").get(0).getAsJsonObject();
        assertEquals(2, pile.get("amount").getAsInt());
        assertEquals(996, pile.get("item").getAsInt());

        Answer icon = get("/api/icons/996-" + listing.json().get("version").getAsString() + ".png");
        assertEquals(200, icon.status());
        assertEquals("image/png", icon.headers().get("Content-Type"));
        assertEquals("private, max-age=31536000, immutable", icon.headers().get("Cache-Control"));
        assertTrue(icon.body().contains("PNG"));
    }

    @Test
    void iconsAreOnlyForThoseWhoAreSignedIn() {
        addRoutes(cache);
        String version = get("/api/icons").json().get("version").getAsString();
        for (String path : new String[]{"/api/icons", "/api/icons/995-" + version + ".png"}) {
            Answer answer = dashboard.connect().get(path);
            assertEquals(401, answer.status());
            assertFalse(answer.body().contains("PNG"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999-%s.png", "7956-%s.png", "-1-%s.png", "123456-%s.png", "995.png", "995-%s",
            "995-%s.gif", "995-00000000.png", "..%%2f995-%s.png"})
    void otherNamesAreNotFound(String name) {
        addRoutes(cache);
        String version = get("/api/icons").json().get("version").getAsString();
        assertEquals(404, get("/api/icons/" + name.formatted(version)).status());
    }

    @Test
    void cacheThatCannotBeReadIsReported() {
        addRoutes(new Cache());
        for (String path : new String[]{"/api/icons", "/api/icons/995-00000000.png"}) {
            Answer answer = get(path);
            assertEquals(500, answer.status());
            assertEquals("The icon could not be drawn.", answer.json().get("error").getAsString());
        }
    }
}
