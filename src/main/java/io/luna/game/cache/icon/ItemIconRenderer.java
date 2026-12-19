package io.luna.game.cache.icon;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.luna.game.cache.Archive;
import io.luna.game.cache.Cache;
import io.luna.game.cache.CacheUtils;
import io.netty.buffer.ByteBuf;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * Draws the pictures that items have in the inventory.
 * <p>
 * The cache has no such pictures. Like the client, this draws each one from the item's 3D model, which takes less than
 * a millisecond. Not thread safe.
 *
 * @author cbartram
 */
public final class ItemIconRenderer {

    /**
     * The pixels along the side of an icon.
     */
    public static final int SIZE = 32;

    /**
     * Part of the {@link #version()}. Raise it when a change to this package makes icons look different.
     */
    private static final int DRAWING = 1;

    /**
     * Where the cache keeps the archives with the item definitions and the textures, and its models.
     */
    private static final int ARCHIVES = 0;
    private static final int DEFINITIONS = 2;
    private static final int TEXTURES = 6;
    private static final int MODELS = 1;

    /**
     * The most textures there can be.
     */
    private static final int TEXTURE_COUNT = 50;

    private static final int OUTLINE = 0x000001;
    private static final int SHADOW = 0x302020;

    /**
     * The amount that picks the looks of the item on a bank note.
     */
    private static final int NOTED_AMOUNT = 10;

    /**
     * From some amount on, a stack has the icon of another item.
     *
     * @param amount The smallest such amount.
     * @param item The item whose icon it has.
     */
    public record Stack(int amount, int item) {
    }

    private final Cache cache;

    /**
     * The looks of every item by its id.
     */
    private final List<ItemLook> looks;

    private final IconTexture[] textures = new IconTexture[TEXTURE_COUNT];

    private final IconColors colors = new IconColors();

    private final String version;

    /**
     * Reads what all icons share.
     *
     * @param cache An open cache, which has to stay open.
     * @throws IOException If the cache cannot be read.
     */
    public ItemIconRenderer(Cache cache) throws IOException {
        this.cache = cache;
        Archive definitions = Archive.decode(cache.getFile(ARCHIVES, DEFINITIONS));
        ByteBuf data = definitions.getFileData("obj.dat");
        var checksum = new CRC32();
        checksum.update(DRAWING);
        checksum.update(data.nioBuffer());
        version = String.format("%08x", checksum.getValue());
        looks = readLooks(data, definitions.getFileData("obj.idx"));
        Archive archive = Archive.decode(cache.getFile(ARCHIVES, TEXTURES));
        for (int id = 0; id < TEXTURE_COUNT; id++) {
            textures[id] = IconTexture.read(archive, id);
        }
    }

    private static List<ItemLook> readLooks(ByteBuf data, ByteBuf index) {
        ImmutableList.Builder<ItemLook> looks = ImmutableList.builder();
        int start = Short.BYTES;
        for (int left = index.readUnsignedShort(); left > 0; left--) {
            data.readerIndex(start);
            looks.add(ItemLook.read(data));
            start += index.readUnsignedShort();
        }
        return looks.build();
    }

    /**
     * @return Eight hexadecimal digits that change whenever an icon may look different.
     */
    public String version() {
        return version;
    }

    /**
     * @return The icons of larger amounts by item, from the smallest amount up. Other items always have the same icon.
     */
    public Map<Integer, List<Stack>> stacks() {
        ImmutableMap.Builder<Integer, List<Stack>> stacks = ImmutableMap.builder();
        for (int id = 0; id < looks.size(); id++) {
            List<ItemLook.Stack> larger = looks.get(id).stacks;
            if (!larger.isEmpty()) {
                stacks.put(id, larger.stream().map(stack -> new Stack(stack.amount(), stack.item())).toList());
            }
        }
        return stacks.build();
    }

    /**
     * Draws the icon of one item, which for a bank note is the item on paper.
     *
     * @param id The item's id. Any number will do.
     * @return A square image with a see-through background, or nothing if there is no such item or it has no model.
     * @throws IOException If the model is there but cannot be read.
     */
    public Optional<BufferedImage> draw(int id) throws IOException {
        if (id < 0 || id >= looks.size()) {
            return Optional.empty();
        }
        ItemLook look = looks.get(id);
        int[] pixels;
        if (look.paper == -1) {
            pixels = drawModel(look, look.zoom);
            if (pixels != null) {
                addShadow(pixels);
            }
        } else {
            pixels = drawNote(look);
        }
        if (pixels == null) {
            return Optional.empty();
        }
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, SIZE, SIZE, Arrays.stream(pixels).map(rgb -> rgb == 0 ? 0 : rgb | 0xff << 24).toArray(), 0,
                SIZE);
        return Optional.of(image);
    }

    /**
     * Draws a smaller icon of the item onto the paper.
     */
    private int[] drawNote(ItemLook note) throws IOException {
        ItemLook paperLook = looks.get(note.paper);
        int[] paper = drawModel(paperLook, paperLook.zoom);
        ItemLook noted = looks.get(note.notedItem);
        for (ItemLook.Stack stack : looks.get(note.notedItem).stacks) {
            noted = stack.amount() <= NOTED_AMOUNT ? looks.get(stack.item()) : noted;
        }
        int[] item = drawModel(noted, noted.zoom * 3 / 2);
        if (paper == null || item == null) {
            return null;
        }
        addShadow(paper);
        Arrays.setAll(paper, place -> item[place] == 0 ? paper[place] : item[place]);
        return paper;
    }

    /**
     * Draws a model with an outline.
     *
     * @return The RGB value of every pixel, or {@code null} if the cache does not have the model.
     */
    private int[] drawModel(ItemLook look, int zoom) throws IOException {
        ByteBuf packed = cache.getFile(MODELS, look.model);
        if (!packed.isReadable()) {
            return null;
        }
        var icon = new IconRaster();
        new IconModel(CacheUtils.unzip(packed)).draw(look, zoom, colors, textures, icon);
        addOutline(icon.pixels());
        return icon.pixels();
    }

    private static void addOutline(int[] pixels) {
        int[] drawn = pixels.clone();
        for (int place = 0; place < pixels.length; place++) {
            int x = place % SIZE;
            boolean besideItem = x > 0 && drawn[place - 1] > OUTLINE || x < SIZE - 1 && drawn[place + 1] > OUTLINE
                    || place >= SIZE && drawn[place - SIZE] > OUTLINE
                    || place < pixels.length - SIZE && drawn[place + SIZE] > OUTLINE;
            if (drawn[place] == 0 && besideItem) {
                pixels[place] = OUTLINE;
            }
        }
    }

    private static void addShadow(int[] pixels) {
        int[] drawn = pixels.clone();
        for (int place = SIZE; place < pixels.length; place++) {
            if (drawn[place] == 0 && place % SIZE > 0 && drawn[place - SIZE - 1] != 0) {
                pixels[place] = SHADOW;
            }
        }
    }
}
