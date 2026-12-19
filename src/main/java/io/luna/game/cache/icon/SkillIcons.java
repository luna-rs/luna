package io.luna.game.cache.icon;

import io.luna.game.cache.Archive;
import io.luna.game.cache.Cache;
import io.luna.game.cache.CacheUtils;
import io.luna.game.model.mob.Skill;
import io.netty.buffer.ByteBuf;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;

/**
 * The icons of all skills as the game's skills tab shows them, beside each other on one sheet.
 * <p>
 * Unlike the icons of items, these are in the cache as finished sprites. Immutable.
 *
 * @author cbartram
 */
public final class SkillIcons {

    /**
     * The pixels along the side of an icon.
     */
    public static final int SIZE = 25;

    /**
     * Where the cache keeps the archive with the sprites.
     */
    private static final int ARCHIVES = 0;
    private static final int MEDIA = 4;

    /**
     * The sprite of each skill in the order of {@link Skill#NAMES}: the file it is in and its number there.
     */
    private static final Sprite[] SPRITES = {
            new Sprite("staticons", 0), new Sprite("staticons", 2), new Sprite("staticons", 1),
            new Sprite("staticons", 6), new Sprite("staticons", 3), new Sprite("staticons", 4),
            new Sprite("staticons", 5), new Sprite("staticons", 15), new Sprite("staticons", 17),
            new Sprite("staticons", 11), new Sprite("staticons", 14), new Sprite("staticons", 16),
            new Sprite("staticons", 10), new Sprite("staticons", 13), new Sprite("staticons", 12),
            new Sprite("staticons", 8), new Sprite("staticons", 7), new Sprite("staticons", 9),
            new Sprite("staticons2", 1), new Sprite("staticons2", 2), new Sprite("staticons2", 0)
    };

    private record Sprite(String file, int number) {
    }

    private final BufferedImage sheet = new BufferedImage(SPRITES.length * SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);

    private final String version;

    /**
     * Draws the sheet.
     *
     * @param cache An open cache, which is not needed afterwards.
     * @throws IOException If the cache cannot be read.
     */
    public SkillIcons(Cache cache) throws IOException {
        Archive media = Archive.decode(cache.getFile(ARCHIVES, MEDIA));
        for (int skill = 0; skill < SPRITES.length; skill++) {
            draw(media, SPRITES[skill], skill * SIZE);
        }
        int[] pixels = sheet.getRGB(0, 0, sheet.getWidth(), SIZE, null, 0, sheet.getWidth());
        ByteBuffer bytes = ByteBuffer.allocate(pixels.length * Integer.BYTES);
        bytes.asIntBuffer().put(pixels);
        var checksum = new CRC32();
        checksum.update(bytes);
        version = String.format("%08x", checksum.getValue());
    }

    /**
     * Draws a sprite in its box.
     *
     * @param media The archive with the sprites.
     * @param sprite What to draw.
     * @param boxLeft Where its box starts on the sheet.
     */
    private void draw(Archive media, Sprite sprite, int boxLeft) throws IOException {
        ByteBuf data = media.getFileData(sprite.file + ".dat");
        ByteBuf index = media.getFileData("index.dat");
        index.readerIndex(data.readUnsignedShort());

        int boxWidth = index.readUnsignedShort();
        int boxHeight = index.readUnsignedShort();
        if (boxWidth != SIZE || boxHeight != SIZE) {
            throw new IOException(sprite + " has a box of " + boxWidth + " by " + boxHeight + " pixels.");
        }
        // The first color is see-through.
        int[] palette = new int[index.readUnsignedByte()];
        for (int color = 1; color < palette.length; color++) {
            palette[color] = 0xff << 24 | CacheUtils.readMedium(index);
        }
        for (int before = 0; before < sprite.number; before++) {
            index.skipBytes(2 * Byte.BYTES);
            data.skipBytes(index.readUnsignedShort() * index.readUnsignedShort());
            index.skipBytes(Byte.BYTES);
        }

        // The sprite leaves out empty edges of its box.
        int left = boxLeft + index.readUnsignedByte();
        int top = index.readUnsignedByte();
        int width = index.readUnsignedShort();
        int height = index.readUnsignedShort();
        boolean byColumn = index.readUnsignedByte() == 1;
        for (int place = 0; place < width * height; place++) {
            int x = byColumn ? place / height : place % width;
            int y = byColumn ? place % height : place / width;
            sheet.setRGB(left + x, top + y, palette[data.readUnsignedByte()]);
        }
    }

    /**
     * @return The icons from left to right in the order of {@link Skill#NAMES}, each a square of {@link #SIZE} pixels
     * with a see-through background.
     */
    public BufferedImage sheet() {
        return sheet;
    }

    /**
     * @return Eight hexadecimal digits that change whenever the sheet looks different.
     */
    public String version() {
        return version;
    }
}
