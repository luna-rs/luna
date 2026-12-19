package io.luna.game.cache.icon;

import io.luna.game.cache.CacheUtils;
import io.netty.buffer.ByteBuf;

import java.util.ArrayList;
import java.util.List;

/**
 * How an item looks in the inventory, read from its definition in the cache.
 *
 * @author cbartram
 */
final class ItemLook {

    /**
     * A packed color of the model that this item has another one in place of.
     */
    record ColorChange(int from, int to) {
    }

    /**
     * Another item whose looks a stack takes on from some amount, such as the larger piles of coins.
     */
    record Stack(int amount, int item) {
    }

    int model;

    int zoom = 2000;

    /**
     * How the model is turned, where a full turn is 2048.
     */
    int rotationX;

    int rotationY;

    int rotationZ;

    /**
     * How far the model is moved.
     */
    int offsetX;

    int offsetY;

    /**
     * The size of the model in 128ths.
     */
    int scaleX = 128;

    int scaleY = 128;

    int scaleZ = 128;

    /**
     * What is added to the light on every icon.
     */
    int ambient;

    int contrast;

    final List<ColorChange> colors = new ArrayList<>();

    /**
     * The looks of larger amounts, from the smallest up. Empty for an item that always looks the same.
     */
    final List<Stack> stacks = new ArrayList<>();

    /**
     * The item that a bank note stands for, and the item whose looks are its paper. Both are -1 for other items.
     */
    int notedItem = -1;

    int paper = -1;

    /**
     * Reads one definition. What has nothing to do with the looks is skipped.
     *
     * @param data The definitions, positioned at the start of one.
     */
    static ItemLook read(ByteBuf data) {
        var look = new ItemLook();
        for (int opcode; (opcode = data.readUnsignedByte()) != 0; ) {
            switch (opcode) {
                case 1 -> look.model = data.readUnsignedShort();
                case 4 -> look.zoom = data.readUnsignedShort();
                case 5 -> look.rotationX = data.readUnsignedShort();
                case 6 -> look.rotationY = data.readUnsignedShort();
                case 7 -> look.offsetX = data.readShort();
                case 8 -> look.offsetY = data.readShort();
                case 40 -> {
                    for (int left = data.readUnsignedByte(); left > 0; left--) {
                        look.colors.add(new ColorChange(data.readUnsignedShort(), data.readUnsignedShort()));
                    }
                }
                case 95 -> look.rotationZ = data.readUnsignedShort();
                case 97 -> look.notedItem = data.readUnsignedShort();
                case 98 -> look.paper = data.readUnsignedShort();
                case 100, 101, 102, 103, 104, 105, 106, 107, 108, 109 -> {
                    int item = data.readUnsignedShort();
                    int amount = data.readUnsignedShort();
                    if (amount != 0) {
                        look.stacks.add(new Stack(amount, item));
                    }
                }
                case 110 -> look.scaleX = data.readUnsignedShort();
                case 111 -> look.scaleY = data.readUnsignedShort();
                case 112 -> look.scaleZ = data.readUnsignedShort();
                case 113 -> look.ambient = data.readByte();
                case 114 -> look.contrast = data.readByte() * 5;
                default -> skip(opcode, data);
            }
        }
        return look;
    }

    private static void skip(int opcode, ByteBuf data) {
        switch (opcode) {
            // Whether it stacks and whether it is for members.
            case 11, 16 -> {
            }
            // Its name, its description and its options.
            case 2, 3, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39 -> CacheUtils.readString(data);
            // Its value.
            case 12 -> data.skipBytes(Integer.BYTES);
            // Its models on a player and in dialogues.
            case 23, 25 -> data.skipBytes(Short.BYTES + Byte.BYTES);
            case 10, 24, 26, 78, 79, 90, 91, 92, 93 -> data.skipBytes(Short.BYTES);
            // Its team.
            case 115 -> data.skipBytes(Byte.BYTES);
            default -> throw new IllegalArgumentException("Unknown item opcode " + opcode + ".");
        }
    }
}
