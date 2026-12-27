package io.luna.game.model.item;

import java.util.Arrays;

/**
 * Classifies equipment associated with a god. Each alignment has its own bit so mixed gear can count for several gods
 * at once.
 *
 * @author lare96
 */
public enum GodAlignment {

    /**
     * Equipment aligned with Saradomin.
     */
    SARADOMIN(
            1716, // Unblessed symbol
            1718, // Holy symbol
            2412, // Saradomin cape
            2415, // Saradomin staff
            2661, // Saradomin plate
            2663, // Saradomin legs
            2665, // Saradomin full
            2667, // Saradomin kite
            3479, // Saradomin skirt
            3839, // Damaged book
            3840, // Holy book
            4037, // Saradomin banner
            4041, // Hooded cloak
            4513, // Castlewars hood
            4514, // Castlewars cloak
            6762  // Saradomin mjolnir
    ),

    /**
     * Equipment aligned with Guthix.
     */
    GUTHIX(
            2413, // Guthix cape
            2416, // Guthix staff
            2669, // Guthix platebody
            2671, // Guthix platelegs
            2673, // Guthix full helm
            2675, // Guthix kiteshield
            3480, // Guthix plateskirt
            3843, // Damaged book
            3844, // Book of balance
            6760  // Guthix mjolnir
    ),

    /**
     * Equipment aligned with Zamorak.
     */
    ZAMORAK(
            1033, // Zamorak robe
            1035, // Zamorak robe
            1722, // Unpowered symbol
            1724, // Unholy symbol
            2414, // Zamorak cape
            2417, // Zamorak staff
            2653, // Zamorak platebody
            2655, // Zamorak platelegs
            2657, // Zamorak full helm
            2659, // Zamorak kiteshield
            3478, // Zamorak plateskirt
            3841, // Damaged book
            3842, // Unholy book
            4039, // Zamorak banner
            4042, // Hooded cloak
            4515, // Castlewars hood
            4516, // Castlewars cloak
            6764  // Zamorak mjolnir
    );

    private static final int[] MASK_BY_ITEM_ID = indexItemMasks();

    private final int mask = 1 << ordinal();
    private final int[] itemIds;

    GodAlignment(int... itemIds) {
        this.itemIds = itemIds;
    }

    /**
     * Returns the bit representing this alignment in an equipment mask.
     */
    public int mask() {
        return mask;
    }

    /**
     * Returns the alignment bits for an item, or zero for an empty slot or unaligned item.
     */
    static int maskFor(Item item) {
        if (item == null) {
            return 0;
        }
        int id = item.getId();
        return id >= 0 && id < MASK_BY_ITEM_ID.length ? MASK_BY_ITEM_ID[id] : 0;
    }

    private static int[] indexItemMasks() {
        GodAlignment[] alignments = values();
        int maxId = Arrays.stream(alignments).flatMapToInt(god -> Arrays.stream(god.itemIds)).max().orElseThrow();
        int[] masks = new int[maxId + 1];
        for (GodAlignment god : alignments) {
            for (int id : god.itemIds) {
                masks[id] |= god.mask;
            }
        }
        return masks;
    }
}
