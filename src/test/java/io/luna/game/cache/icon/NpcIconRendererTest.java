package io.luna.game.cache.icon;

import api.bot.webwalk.TestCache;
import io.luna.game.cache.Cache;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the pictures of NPCs that are drawn from the 377 cache.
 *
 * @author cbartram
 */
final class NpcIconRendererTest {

    /**
     * Bosses of very different sizes, some of which are put together from several models.
     */
    private static final int[] BOSSES = {50, 1158, 1160, 2025, 2026, 2030, 2745, 2881, 2883, 3200, 3340};

    private static Cache cache;

    private static NpcIconRenderer icons;

    @BeforeAll
    static void openCache() throws IOException {
        TestCache.INSTANCE.require377();
        cache = new Cache();
        cache.open();
        icons = new NpcIconRenderer(cache);
    }

    @AfterAll
    static void closeCache() {
        if (cache != null) {
            cache.close();
        }
    }

    private static boolean isDrawn(BufferedImage picture, int x, int y) {
        return picture.getRGB(x, y) >>> 24 != 0;
    }

    @Test
    void everyBossFillsItsPictureWithoutTouchingTheEdge() throws IOException {
        int size = NpcIconRenderer.SIZE;
        for (int id : BOSSES) {
            BufferedImage picture = icons.draw(id).orElseThrow();
            assertEquals(size, picture.getWidth());
            int[] columns = IntStream.range(0, size).filter(x ->
                    IntStream.range(0, size).anyMatch(y -> isDrawn(picture, x, y))).toArray();
            int[] rows = IntStream.range(0, size).filter(y ->
                    IntStream.range(0, size).anyMatch(x -> isDrawn(picture, x, y))).toArray();
            int width = columns[columns.length - 1] - columns[0];
            int height = rows[rows.length - 1] - rows[0];
            assertTrue(Math.max(width, height) > size * 0.85, id + " is " + width + " by " + height);
            assertTrue(columns[0] > 0 && rows[0] > 0 && columns[columns.length - 1] < size - 1
                    && rows[rows.length - 1] < size - 1, id + " touches the edge");
        }
    }

    @Test
    void drawingTwiceGivesTheSamePicture() throws IOException {
        int[] first = icons.draw(3340).orElseThrow().getRGB(0, 0, 128, 128, null, 0, 128);
        int[] second = icons.draw(3340).orElseThrow().getRGB(0, 0, 128, 128, null, 0, 128);
        assertTrue(Arrays.equals(first, second));
    }

    @Test
    void otherIdsHaveNoPicture() throws IOException {
        for (int id : new int[]{-1, 60_000, Integer.MAX_VALUE}) {
            assertTrue(icons.draw(id).isEmpty(), "NPC " + id);
        }
    }

    @Test
    void theLowestIdStandsForAName() {
        assertEquals(Map.of("Kalphite Queen", 1158, "Giant Mole", 3340),
                icons.named(id -> id == 1158 || id == 1160 || id == 3340));
    }
}
