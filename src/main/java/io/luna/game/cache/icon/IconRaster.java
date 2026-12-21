package io.luna.game.cache.icon;

/**
 * Draws triangles onto the pixels of an icon. Later ones cover earlier ones.
 * <p>
 * It works in the same fixed point steps as the client, so that the edges of an icon fall on the same pixels.
 *
 * @author cbartram
 */
final class IconRaster {

    /**
     * How a triangle is colored in.
     */
    @FunctionalInterface
    interface Paint {

        /**
         * @param x The pixel's column.
         * @param y The pixel's row.
         * @param light The light there, with 8 bits after the point.
         * @return The RGB value, or 0 to leave the pixel as it is.
         */
        int at(int x, int y, int light);
    }

    /**
     * A corner of a triangle on the icon.
     *
     * @param light The light on it. Between the corners it changes evenly.
     */
    record Corner(int x, int y, int light) {
    }

    /**
     * The side of a triangle between two corners, which is followed from the top to the bottom. Its position has
     * 16 bits after the point and its light has 15.
     */
    private record Side(Corner top, int slope, int fade) {

        private Side(Corner top, Corner bottom) {
            this(top, slope(bottom.x - top.x << 16, bottom.y - top.y),
                    slope(bottom.light - top.light << 15, bottom.y - top.y));
        }

        private static int slope(int change, int rows) {
            return rows == 0 ? 0 : change / rows;
        }

        private int xAt(int y) {
            return (top.x << 16) + slope * (y - top.y) >> 16;
        }

        private int lightAt(int y) {
            return (top.light << 15) + fade * (y - top.y) >> 7;
        }
    }

    /**
     * The pixels along the side of the icon.
     */
    private final int size;

    /**
     * The RGB value of every pixel, row by row. 0 is see-through.
     */
    private final int[] pixels;

    /**
     * @param size The pixels along the side of the icon.
     */
    IconRaster(int size) {
        this.size = size;
        pixels = new int[size * size];
    }

    /**
     * @return The column and the row of the middle, where the model's origin is.
     */
    int center() {
        return size / 2;
    }

    /**
     * @return The pixels themselves, not a copy.
     */
    int[] pixels() {
        return pixels;
    }

    /**
     * Draws a triangle.
     *
     * @param transparency How much shows through it, from 0 for nothing to 255.
     * @param paint Its colors.
     */
    void draw(Corner a, Corner b, Corner c, int transparency, Paint paint) {
        Corner top = a.y <= b.y && a.y <= c.y ? a : b.y <= c.y ? b : c;
        Corner bottom = a.y > b.y && a.y > c.y ? a : b.y > c.y ? b : c;
        Corner middle = a != top && a != bottom ? a : b != top && b != bottom ? b : c;
        Side whole = new Side(top, bottom);
        Side upper = new Side(top, middle);
        Side lower = new Side(middle, bottom);
        for (int y = Math.max(0, top.y); y < Math.min(size, bottom.y); y++) {
            Side other = y < middle.y ? upper : lower;
            boolean wholeIsLeft = whole.xAt(y) < other.xAt(y);
            row(y, wholeIsLeft ? whole : other, wholeIsLeft ? other : whole, transparency, paint);
        }
    }

    private void row(int y, Side left, Side right, int transparency, Paint paint) {
        int start = left.xAt(y);
        int end = right.xAt(y);
        if (start >= end) {
            return;
        }
        int light = left.lightAt(y);
        int step = (right.lightAt(y) - light) / (end - start);
        // Like the client, this leaves out the last column.
        for (int x = Math.max(0, start); x < Math.min(size - 1, end); x++) {
            int rgb = paint.at(x, y, light + step * (x - start));
            if (rgb != 0) {
                int place = x + y * size;
                pixels[place] = transparency == 0 ? rgb : blend(rgb, pixels[place], transparency);
            }
        }
    }

    private static int blend(int over, int under, int transparency) {
        return part(over, 256 - transparency) + part(under, transparency);
    }

    /**
     * Takes some 256ths of every channel of a color.
     */
    private static int part(int rgb, int share) {
        return ((rgb & 0xff00ff) * share >> 8 & 0xff00ff) + ((rgb & 0xff00) * share >> 8 & 0xff00);
    }
}
