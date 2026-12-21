package io.luna.game.cache.icon;

import io.luna.game.cache.Archive;
import io.luna.game.cache.Cache;
import io.luna.game.cache.CacheUtils;
import io.netty.buffer.ByteBuf;

import java.io.IOException;

/**
 * One of the images that are stretched over the faces of models, such as the one of the fire cape.
 *
 * @param pixels The RGB value of every pixel, row by row. 0 is see-through.
 * @author cbartram
 */
record IconTexture(int[] pixels) {

    /**
     * The pixels along the side of a texture. The cache has smaller ones, which are scaled up.
     */
    static final int SIZE = 128;

    /**
     * Where the cache keeps the archive with the textures, and the most of them there can be.
     */
    private static final int ARCHIVES = 0;
    private static final int TEXTURES = 6;
    private static final int COUNT = 50;

    /**
     * The bits of a color that the client keeps, so that it can darken all channels with one shift.
     */
    private static final int DARKENED_BITS = 0xf8f8ff;

    /**
     * Reads every texture.
     *
     * @param cache An open cache.
     * @return The textures by their number, with {@code null} for each that the cache does not have.
     * @throws IOException If the cache cannot be read.
     */
    static IconTexture[] readAll(Cache cache) throws IOException {
        Archive archive = Archive.decode(cache.getFile(ARCHIVES, TEXTURES));
        IconTexture[] textures = new IconTexture[COUNT];
        for (int id = 0; id < COUNT; id++) {
            textures[id] = read(archive, id);
        }
        return textures;
    }

    /**
     * Reads a texture from its archive.
     *
     * @param archive The archive with the textures.
     * @param id The number of the texture.
     * @return The texture, or {@code null} if the cache has none of that number.
     * @throws IOException If the texture is there but cannot be read.
     */
    private static IconTexture read(Archive archive, int id) throws IOException {
        ByteBuf data = archive.getFileData(id + ".dat");
        if (!data.isReadable()) {
            return null;
        }
        ByteBuf index = archive.getFileData("index.dat");
        index.readerIndex(data.readUnsignedShort());

        // The image may leave out empty edges of the square it stands in.
        int size = index.readUnsignedShort();
        index.skipBytes(Short.BYTES);
        int[] palette = new int[index.readUnsignedByte()];
        for (int color = 1; color < palette.length; color++) {
            palette[color] = opaque(IconColors.brighten(CacheUtils.readMedium(index)));
        }
        int left = index.readUnsignedByte();
        int top = index.readUnsignedByte();
        int width = index.readUnsignedShort();
        int height = index.readUnsignedShort();
        boolean byColumn = index.readUnsignedByte() == 1;

        int[] square = new int[size * size];
        for (int place = 0; place < width * height; place++) {
            int x = byColumn ? place / height : place % width;
            int y = byColumn ? place % height : place / width;
            square[left + x + (top + y) * size] = palette[data.readUnsignedByte()];
        }
        return new IconTexture(scale(square, size));
    }

    private static int opaque(int rgb) {
        int kept = rgb & DARKENED_BITS;
        return kept == 0 ? 1 : kept;
    }

    private static int[] scale(int[] square, int size) {
        int[] pixels = new int[SIZE * SIZE];
        for (int place = 0; place < pixels.length; place++) {
            int x = place % SIZE * size / SIZE;
            int y = place / SIZE * size / SIZE;
            pixels[place] = square[x + y * size];
        }
        return pixels;
    }

    /**
     * Reads a pixel in the shade. The client has four steps that each take an eighth of the light, and then starts
     * again from half of it.
     *
     * @param x From 0 to 127.
     * @param y Any number, since a texture repeats itself downwards.
     * @param shade How dark it is, from 0 to 127.
     * @return The RGB value, or 0 if the texture is see-through there.
     */
    int shaded(int x, int y, int shade) {
        int rgb = pixels[x + (y & SIZE - 1) * SIZE];
        int taken = ((shade & 0x10) == 0 ? 0 : rgb >>> 3) + ((shade & 0x20) == 0 ? 0 : rgb >>> 2);
        return (rgb - taken & DARKENED_BITS) >>> (shade >> 6);
    }
}
