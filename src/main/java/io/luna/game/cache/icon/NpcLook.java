package io.luna.game.cache.icon;

import io.luna.game.cache.CacheUtils;
import io.luna.game.cache.icon.ItemLook.ColorChange;
import io.netty.buffer.ByteBuf;

import java.util.stream.IntStream;

/**
 * How an NPC looks, read from its definition in the cache.
 *
 * @author cbartram
 */
final class NpcLook {

    String name = "null";

    /**
     * The models it is put together from.
     */
    int[] models = {};

    /**
     * How its models are changed and turned.
     */
    final ItemLook pose = new ItemLook();

    /**
     * Reads one definition. What has nothing to do with the looks is skipped.
     *
     * @param data The definitions, positioned at the start of one.
     */
    static NpcLook read(ByteBuf data) {
        var look = new NpcLook();
        for (int opcode; (opcode = data.readUnsignedByte()) != 0; ) {
            switch (opcode) {
                case 1 -> look.models = shorts(data);
                case 2 -> look.name = CacheUtils.readString(data);
                case 40 -> {
                    for (int left = data.readUnsignedByte(); left > 0; left--) {
                        look.pose.colors.add(new ColorChange(data.readUnsignedShort(), data.readUnsignedShort()));
                    }
                }
                case 97 -> look.pose.scaleX = look.pose.scaleZ = data.readUnsignedShort();
                case 98 -> look.pose.scaleY = data.readUnsignedShort();
                case 100 -> look.pose.ambient = data.readByte();
                case 101 -> look.pose.contrast = data.readByte() * 5;
                default -> skip(opcode, data);
            }
        }
        return look;
    }

    private static int[] shorts(ByteBuf data) {
        return IntStream.range(0, data.readUnsignedByte()).map(index -> data.readUnsignedShort()).toArray();
    }

    private static void skip(int opcode, ByteBuf data) {
        switch (opcode) {
            // Whether it is on the minimap and whether it is drawn over others.
            case 93, 99, 107 -> {
            }
            // Its description and its options.
            case 3, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39 -> CacheUtils.readString(data);
            // Its size.
            case 12 -> data.skipBytes(Byte.BYTES);
            // The animations for standing and walking, its combat level, its head icon and how fast it turns.
            case 13, 14, 90, 91, 92, 95, 102, 103 -> data.skipBytes(Short.BYTES);
            case 17 -> data.skipBytes(4 * Short.BYTES);
            // Its models in dialogues.
            case 60 -> shorts(data);
            // The other NPCs it turns into.
            case 106 -> {
                data.skipBytes(2 * Short.BYTES);
                data.skipBytes((data.readUnsignedByte() + 1) * Short.BYTES);
            }
            default -> throw new IllegalArgumentException("Unknown NPC opcode " + opcode + ".");
        }
    }
}
