package io.luna.net.dashboard;

import api.bot.webwalk.TestCache;
import io.luna.game.cache.Cache;
import io.luna.game.model.mob.combat.state.NpcCombatContext;
import io.luna.net.dashboard.DashboardFixture.Answer;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * Tests the routes that send the icons of items and skills.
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
    void listingNamesTheSheetWithTheSkills() {
        addRoutes(cache);
        var skills = get("/api/icons").json().getAsJsonObject("skills");
        assertEquals(25, skills.get("size").getAsInt());
        String file = skills.get("file").getAsString();
        assertTrue(file.matches("skills-[0-9a-f]{8}\\.png"), file);

        Answer sheet = get("/api/icons/" + file);
        assertEquals(200, sheet.status());
        assertEquals("image/png", sheet.headers().get("Content-Type"));
        assertEquals("private, max-age=31536000, immutable", sheet.headers().get("Cache-Control"));
        assertTrue(sheet.body().contains("PNG"));
    }

    @Test
    void listingNamesTheBossesWithTheirPictures() {
        NpcCombatContext.setBosses(Set.of(1158, 1160, 3340));
        try {
            addRoutes(cache);
            var npcs = get("/api/icons").json().getAsJsonObject("npcs");
            assertEquals(Set.of("Kalphite Queen", "Giant Mole"), npcs.getAsJsonObject("bosses").keySet());
            assertEquals(1158, npcs.getAsJsonObject("bosses").get("Kalphite Queen").getAsInt());
            String version = npcs.get("version").getAsString();

            Answer picture = get("/api/icons/npc-3340-" + version + ".png");
            assertEquals(200, picture.status());
            assertEquals("private, max-age=31536000, immutable", picture.headers().get("Cache-Control"));
            assertTrue(picture.body().contains("PNG"));
            for (String name : new String[]{"npc-99999-" + version, "npc-3340-00000000", "npc--1-" + version}) {
                assertEquals(404, get("/api/icons/" + name + ".png").status(), name);
            }
        } finally {
            NpcCombatContext.setBosses(Set.of());
        }
    }

    @Test
    void itemsHaveIconsWithoutTheSkills() throws IOException {
        Cache withoutSprites = spy(cache);
        doReturn(Unpooled.EMPTY_BUFFER).when(withoutSprites).getFile(0, 4);
        addRoutes(withoutSprites);

        Answer listing = get("/api/icons");
        assertEquals(200, listing.status());
        assertFalse(listing.json().has("skills"));
        String version = listing.json().get("version").getAsString();
        assertEquals(200, get("/api/icons/995-" + version + ".png").status());
        assertEquals(404, get("/api/icons/skills-00000000.png").status());
    }

    @Test
    void iconsAreOnlyForThoseWhoAreSignedIn() {
        addRoutes(cache);
        var listing = get("/api/icons").json();
        String version = listing.get("version").getAsString();
        String skills = listing.getAsJsonObject("skills").get("file").getAsString();
        for (String path : new String[]{"/api/icons", "/api/icons/995-" + version + ".png", "/api/icons/" + skills}) {
            Answer answer = dashboard.connect().get(path);
            assertEquals(401, answer.status());
            assertFalse(answer.body().contains("PNG"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999-%s.png", "7956-%s.png", "-1-%s.png", "123456-%s.png", "995.png", "995-%s",
            "995-%s.gif", "995-00000000.png", "..%%2f995-%s.png", "skills-00000000.png", "skills-%s.png", "skills.png",
            "Skills-%s.png", "1skills-%s.png"})
    void otherNamesAreNotFound(String name) {
        addRoutes(cache);
        String version = get("/api/icons").json().get("version").getAsString();
        assertEquals(404, get("/api/icons/" + name.formatted(version)).status());
    }

    @Test
    void cacheThatCannotBeReadIsReported() {
        addRoutes(new Cache());
        for (String path : new String[]{"/api/icons", "/api/icons/995-00000000.png", "/api/icons/skills-00000000.png"}) {
            Answer answer = get(path);
            assertEquals(500, answer.status());
            assertEquals("The icon could not be drawn.", answer.json().get("error").getAsString());
        }
    }
}
