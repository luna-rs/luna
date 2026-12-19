package io.luna.game.cache.icon;

/**
 * Turns the colors of the cache into RGB.
 * <p>
 * The cache packs a color into 16 bits: 6 for the hue, 3 for the saturation and 7 for the lightness. Every color is
 * brightened a little, as the brightness setting of the client does.
 *
 * @author cbartram
 */
final class IconColors {

    /**
     * The exponent that brightens the colors. The client's settings go from 0.9, which is dark, to 0.6.
     */
    private static final double GAMMA = 0.7;

    /**
     * The RGB value of every packed color. None of them is 0, which stands for a pixel that nothing was drawn on.
     */
    private final int[] palette = new int[1 << 16];

    IconColors() {
        for (int packed = 0; packed < palette.length; packed++) {
            double hue = (packed >> 10) / 64.0 + 0.0078125;
            double saturation = (packed >> 7 & 7) / 8.0 + 0.0625;
            double lightness = (packed & 0x7f) / 128.0;
            palette[packed] = Math.max(1, brighten(toRgb(hue, saturation, lightness)));
        }
    }

    /**
     * @param packed A packed color.
     * @return Its RGB value, which is never 0.
     */
    int rgb(int packed) {
        return palette[packed];
    }

    /**
     * Brightens an RGB value by the same amount as the palette.
     */
    static int brighten(int rgb) {
        return brightenChannel(rgb >> 16 & 0xff) << 16 | brightenChannel(rgb >> 8 & 0xff) << 8
                | brightenChannel(rgb & 0xff);
    }

    private static int brightenChannel(int value) {
        return (int) (Math.pow(value / 256.0, GAMMA) * 256.0);
    }

    private static int toRgb(double hue, double saturation, double lightness) {
        double high = lightness < 0.5 ? lightness * (1.0 + saturation)
                : lightness + saturation - lightness * saturation;
        double low = 2.0 * lightness - high;
        int red = (int) (channel(low, high, hue + 1.0 / 3.0) * 256.0);
        int green = (int) (channel(low, high, hue) * 256.0);
        int blue = (int) (channel(low, high, hue - 1.0 / 3.0) * 256.0);
        return (red << 16) + (green << 8) + blue;
    }

    private static double channel(double low, double high, double hue) {
        if (hue > 1.0) {
            hue--;
        } else if (hue < 0.0) {
            hue++;
        }
        if (6.0 * hue < 1.0) {
            return low + (high - low) * 6.0 * hue;
        }
        if (2.0 * hue < 1.0) {
            return high;
        }
        if (3.0 * hue < 2.0) {
            return low + (high - low) * (2.0 / 3.0 - hue) * 6.0;
        }
        return low;
    }
}
