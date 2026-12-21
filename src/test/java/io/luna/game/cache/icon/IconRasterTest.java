package io.luna.game.cache.icon;

import io.luna.game.cache.icon.IconRaster.Corner;
import io.luna.game.cache.icon.IconRaster.Paint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests how the triangles of an icon are drawn.
 *
 * @author cbartram
 */
final class IconRasterTest {

    private static final int RED = 0xff0000;

    private static final int BLUE = 0x0000ff;

    private final IconRaster icon = new IconRaster(ItemIconRenderer.SIZE);

    private static Paint plain(int rgb) {
        return (x, y, light) -> rgb;
    }

    private void draw(int[] a, int[] b, int[] c, int transparency, Paint paint) {
        icon.draw(new Corner(a[0], a[1], 0), new Corner(b[0], b[1], 0), new Corner(c[0], c[1], 0), transparency, paint);
    }

    private int at(int x, int y) {
        return icon.pixels()[x + y * ItemIconRenderer.SIZE];
    }

    private int drawn() {
        int drawn = 0;
        for (int rgb : icon.pixels()) {
            drawn += rgb == 0 ? 0 : 1;
        }
        return drawn;
    }

    @Test
    void cornersMayComeInAnyOrder() {
        int[][] corners = {{4, 4}, {12, 4}, {4, 12}};
        for (int first = 0; first < 3; first++) {
            for (int step = 1; step <= 2; step++) {
                var other = new IconRasterTest();
                other.draw(corners[first], corners[(first + step) % 3], corners[(first + 2 * step) % 3], 0, plain(RED));
                assertEquals(36, other.drawn());
                assertEquals(RED, other.at(4, 4));
                assertEquals(RED, other.at(11, 4));
                assertEquals(RED, other.at(4, 11));
                assertEquals(0, other.at(5, 11));
            }
        }
    }

    @Test
    void whatLeavesTheIconIsCutOff() {
        draw(new int[]{-100, -100}, new int[]{200, -100}, new int[]{-100, 200}, 0, plain(RED));
        assertEquals(31 * 32, drawn());
        assertEquals(0, at(31, 0));
    }

    @Test
    void lightChangesEvenlyBetweenTheCorners() {
        icon.draw(new Corner(0, 0, 0), new Corner(16, 0, 16), new Corner(0, 16, 0), 0, (x, y, light) -> 1 + light);
        assertEquals(1, at(0, 0));
        assertEquals(1 + (4 << 8), at(4, 0));
        assertEquals(1 + (8 << 8), at(8, 0));
        assertEquals(1, at(0, 8));
    }

    @Test
    void laterTrianglesCoverEarlierOnes() {
        int[][] corners = {{0, 0}, {16, 0}, {0, 16}};
        draw(corners[0], corners[1], corners[2], 0, plain(RED));
        draw(corners[0], corners[1], corners[2], 128, plain(BLUE));
        assertEquals(0x7f007f, at(1, 1));
        draw(corners[0], corners[1], corners[2], 0, (x, y, light) -> x == 1 ? 0 : BLUE);
        assertEquals(0x7f007f, at(1, 1));
        assertEquals(BLUE, at(2, 1));
    }

    @Test
    void flatTriangleDrawsNothing() {
        draw(new int[]{2, 5}, new int[]{9, 5}, new int[]{20, 5}, 0, plain(RED));
        assertEquals(0, drawn());
    }
}
