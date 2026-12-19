package io.luna.net.dashboard;

import engine.bot.dashboard.DashboardMapImage;
import engine.bot.dashboard.DashboardMapRenderer;
import engine.bot.dashboard.SmallWorld;
import io.luna.game.model.Position;
import io.luna.net.dashboard.DashboardFixture.Answer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the routes that send the world map.
 *
 * @author cbartram
 */
final class MapRoutesTest {

    private final DashboardFixture dashboard = new DashboardFixture();

    @TempDir
    private Path data;

    private Path folder;

    private String cookie;

    @BeforeEach
    void addRoutes() {
        folder = data.resolve("map");
        new MapRoutes(folder).addTo(dashboard.router);
        cookie = dashboard.signIn();
    }

    private Answer get(String path) {
        return dashboard.connect().get(path, "Cookie", cookie);
    }

    private DashboardMapImage draw() {
        var world = new SmallWorld(Set.of(new Position(3222, 3218, 0)), Set.of());
        return DashboardMapRenderer.INSTANCE.write(world.getTable(), SmallWorld.Companion.getFLOORS(), folder)
                .getImages().getFirst();
    }

    @Test
    void listingIsEmptyWithoutImages() {
        Answer answer = get("/api/map");
        assertEquals(200, answer.status());
        assertEquals("{\"images\":[]}", answer.body());
    }

    @Test
    void drawnImagesAreSentUnderTheirListedNames() throws IOException {
        DashboardMapImage drawn = draw();

        Answer listing = get("/api/map");
        assertEquals("no-store", listing.headers().get("Cache-Control"));
        var image = listing.json().getAsJsonArray("images").get(0).getAsJsonObject();
        assertEquals("SURFACE", image.get("band").getAsString());
        assertEquals(3200, image.get("minX").getAsInt());
        assertEquals(3263, image.get("maxY").getAsInt());

        Answer png = get("/api/map/" + image.get("file").getAsString());
        assertEquals(200, png.status());
        assertEquals("image/png", png.headers().get("Content-Type"));
        assertEquals("nosniff", png.headers().get("X-Content-Type-Options"));
        assertEquals("private, max-age=31536000, immutable", png.headers().get("Cache-Control"));
        assertEquals(Files.size(folder.resolve(drawn.getFile())), Long.parseLong(png.headers().get("Content-Length")));
    }

    @Test
    void mapIsOnlyForThoseWhoAreSignedIn() {
        DashboardMapImage drawn = draw();
        for (String path : new String[]{"/api/map", "/api/map/" + drawn.getFile()}) {
            Answer answer = dashboard.connect().get(path);
            assertEquals(401, answer.status());
            assertFalse(answer.body().contains("PNG"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"map.json", "surface-0-00000000.png", "surface-0.png", "secret.png", "..%5csecret.png",
            "..%2fsecret.png", "%2e%2e%2fsecret.png", "surface-0-00000000.png%00", "surface-9-00000000.png"})
    void onlyImagesAreSent(String file) throws IOException {
        draw();
        Files.writeString(data.resolve("secret.png"), "secret");
        Files.writeString(folder.resolve("secret.png"), "secret");
        int status = get("/api/map/" + file).status();
        assertTrue(status == 404 || status == 400, file + " gave " + status);
    }
}
