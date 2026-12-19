package io.luna.game.cache.icon;

import api.bot.webwalk.TestCache;
import io.luna.game.cache.Cache;
import io.luna.game.cache.icon.ItemIconRenderer.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the icons that are drawn from the 377 cache.
 *
 * @author cbartram
 */
final class ItemIconRendererTest {

    private static final int COINS = 995;
    private static final int RUNE_HELM = 1163;
    private static final int ADAMANT_HELM = 1161;
    private static final int RUNE_HELM_NOTE = 1164;
    private static final int ADAMANT_HELM_NOTE = 1162;

    /**
     * The last item of the cache.
     */
    private static final int LAST_ITEM = 7955;

    private static final int OUTLINE = 0xff000001;
    private static final int SHADOW = 0xff302020;

    private static Cache cache;

    private static ItemIconRenderer icons;

    @BeforeAll
    static void openCache() throws IOException {
        TestCache.INSTANCE.require377();
        cache = new Cache();
        cache.open();
        icons = new ItemIconRenderer(cache);
    }

    @AfterAll
    static void closeCache() {
        if (cache != null) {
            cache.close();
        }
    }

    private static int[] draw(int id) throws IOException {
        BufferedImage icon = icons.draw(id).orElseThrow();
        assertEquals(32, icon.getWidth());
        assertEquals(32, icon.getHeight());
        return icon.getRGB(0, 0, 32, 32, null, 0, 32);
    }

    /**
     * Writes an icon with {@code #} for the item, {@code o} for its outline and {@code s} for its shadow, without the
     * empty rows.
     */
    private static List<String> shapeOf(int[] pixels) {
        List<String> rows = new ArrayList<>();
        for (int row = 0; row < 32; row++) {
            var text = new StringBuilder();
            for (int pixel : Arrays.copyOfRange(pixels, row * 32, row * 32 + 32)) {
                text.append(pixel == 0 ? '.' : pixel == OUTLINE ? 'o' : pixel == SHADOW ? 's' : '#');
            }
            if (!text.toString().matches("\\.+")) {
                rows.add(text.toString());
            }
        }
        return rows;
    }

    @Test
    void coinLooksLikeInTheGame() throws IOException {
        assertEquals(List.of(
                "......oooooo....................",
                "...ooo######o...................",
                "..o#########os..................",
                "..o##########o..................",
                "..o##########os.................",
                "..o##########os.................",
                "...o#######ooss.................",
                "....ooooooosss..................",
                ".....sssssss...................."), shapeOf(draw(COINS)));
    }

    @Test
    void everyItemHasAnIcon() throws IOException {
        for (int id = 0; id <= LAST_ITEM; id++) {
            assertTrue(icons.draw(id).isPresent(), "item " + id);
        }
    }

    @Test
    void otherIdsHaveNoIcon() throws IOException {
        for (int id : new int[]{-1, LAST_ITEM + 1, Integer.MAX_VALUE}) {
            assertTrue(icons.draw(id).isEmpty(), "item " + id);
        }
    }

    @Test
    void itemsThatShareAModelDifferInColor() throws IOException {
        int[] rune = draw(RUNE_HELM);
        int[] adamant = draw(ADAMANT_HELM);
        assertEquals(shapeOf(rune), shapeOf(adamant));
        assertFalse(Arrays.equals(rune, adamant));
    }

    @Test
    void noteShowsItsItemOnPaper() throws IOException {
        int[] rune = draw(RUNE_HELM_NOTE);
        int[] adamant = draw(ADAMANT_HELM_NOTE);
        long different = IntStream.range(0, rune.length).filter(pixel -> rune[pixel] != adamant[pixel]).count();
        assertTrue(different > 20 && different < 300, different + " pixels differ");
        assertEquals(shapeOf(rune), shapeOf(adamant));
    }

    @Test
    void largerStacksHaveOtherIcons() throws IOException {
        assertEquals(List.of(new Stack(2, 996), new Stack(3, 997), new Stack(4, 998), new Stack(5, 999),
                new Stack(25, 1000), new Stack(100, 1001), new Stack(250, 1002), new Stack(1000, 1003),
                new Stack(10000, 1004)), icons.stacks().get(COINS));
        assertFalse(icons.stacks().containsKey(RUNE_HELM));
        assertTrue(shapeOf(draw(1004)).size() > shapeOf(draw(COINS)).size());
    }

    @Test
    void versionOnlyDependsOnTheCache() throws IOException {
        assertTrue(icons.version().matches("[0-9a-f]{8}"), icons.version());
        assertEquals(icons.version(), new ItemIconRenderer(cache).version());
    }
}
