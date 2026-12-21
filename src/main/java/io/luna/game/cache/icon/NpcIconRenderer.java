package io.luna.game.cache.icon;

import com.google.common.collect.ImmutableList;
import io.luna.game.cache.Archive;
import io.luna.game.cache.Cache;
import io.luna.game.cache.CacheUtils;
import io.netty.buffer.ByteBuf;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntPredicate;
import java.util.zip.CRC32;

/**
 * Draws pictures of NPCs from their 3D models, as large as the picture allows. Not thread safe.
 *
 * @author cbartram
 */
public final class NpcIconRenderer {

    /**
     * The pixels along the side of a picture.
     */
    public static final int SIZE = 128;

    /**
     * How many pixels are drawn along each side of one of the picture, which smooths the edges.
     */
    private static final int SAMPLES = 3;

    /**
     * The pixels that stay free on each side.
     */
    private static final int MARGIN = 3;

    /**
     * How an NPC is turned, where a full turn is 2048: a little to the side, and seen from slightly above.
     */
    private static final int PITCH = 100;
    private static final int YAW = 1848;

    /**
     * Part of the {@link #version()}. Raise it when a change to this package makes pictures look different.
     */
    private static final int DRAWING = 1;

    /**
     * Where the cache keeps the archive with the NPC definitions, and its models.
     */
    private static final int ARCHIVES = 0;
    private static final int DEFINITIONS = 2;
    private static final int MODELS = 1;

    private final Cache cache;

    /**
     * The looks of every NPC by its id.
     */
    private final List<NpcLook> looks;

    private final IconTexture[] textures;

    private final IconColors colors = new IconColors();

    private final String version;

    /**
     * Reads what all pictures share.
     *
     * @param cache An open cache, which has to stay open.
     * @throws IOException If the cache cannot be read.
     */
    public NpcIconRenderer(Cache cache) throws IOException {
        this.cache = cache;
        Archive definitions = Archive.decode(cache.getFile(ARCHIVES, DEFINITIONS));
        ByteBuf data = definitions.getFileData("npc.dat");
        var checksum = new CRC32();
        checksum.update(DRAWING);
        checksum.update(data.nioBuffer());
        version = String.format("%08x", checksum.getValue());
        ByteBuf index = definitions.getFileData("npc.idx");
        ImmutableList.Builder<NpcLook> looks = ImmutableList.builder();
        int start = Short.BYTES;
        for (int left = index.readUnsignedShort(); left > 0; left--) {
            data.readerIndex(start);
            looks.add(NpcLook.read(data));
            start += index.readUnsignedShort();
        }
        this.looks = looks.build();
        textures = IconTexture.readAll(cache);
    }

    /**
     * @return Eight hexadecimal digits that change whenever a picture may look different.
     */
    public String version() {
        return version;
    }

    /**
     * Finds NPCs by their names.
     *
     * @param chosen Tells by its id whether an NPC is wanted.
     * @return The lowest id for each name.
     */
    public Map<String, Integer> named(IntPredicate chosen) {
        Map<String, Integer> ids = new LinkedHashMap<>();
        for (int id = 0; id < looks.size(); id++) {
            if (chosen.test(id)) {
                ids.putIfAbsent(looks.get(id).name, id);
            }
        }
        return ids;
    }

    /**
     * Draws one NPC as it stands without any animation.
     *
     * @param id The NPC's id. Any number will do.
     * @return A square picture with a see-through background, or nothing if there is no such NPC or it has no model.
     * @throws IOException If a model is there but cannot be read.
     */
    public Optional<BufferedImage> draw(int id) throws IOException {
        if (id < 0 || id >= looks.size()) {
            return Optional.empty();
        }
        NpcLook look = looks.get(id);
        List<IconModel> parts = new ArrayList<>();
        for (int model : look.models) {
            ByteBuf packed = cache.getFile(MODELS, model);
            if (packed.isReadable()) {
                parts.add(new IconModel(CacheUtils.unzip(packed)));
            }
        }
        if (parts.isEmpty()) {
            return Optional.empty();
        }
        look.pose.rotationX = PITCH;
        look.pose.rotationY = YAW;
        var icon = new IconRaster(SIZE * SAMPLES);
        new IconModel(parts).drawToFit(look.pose, colors, textures, icon, MARGIN * SAMPLES);
        return Optional.of(smooth(icon.pixels()));
    }

    /**
     * Makes each pixel of the picture the average of those that were drawn for it.
     */
    private static BufferedImage smooth(int[] pixels) {
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int place = 0; place < SIZE * SIZE; place++) {
            int x = place % SIZE;
            int y = place / SIZE;
            int drawn = 0;
            int red = 0;
            int green = 0;
            int blue = 0;
            for (int sample = 0; sample < SAMPLES * SAMPLES; sample++) {
                int column = x * SAMPLES + sample % SAMPLES;
                int rgb = pixels[column + (y * SAMPLES + sample / SAMPLES) * SIZE * SAMPLES];
                if (rgb != 0) {
                    drawn++;
                    red += rgb >> 16 & 0xff;
                    green += rgb >> 8 & 0xff;
                    blue += rgb & 0xff;
                }
            }
            if (drawn > 0) {
                int alpha = 255 * drawn / (SAMPLES * SAMPLES);
                image.setRGB(x, y, alpha << 24 | red / drawn << 16 | green / drawn << 8 | blue / drawn);
            }
        }
        return image;
    }
}
