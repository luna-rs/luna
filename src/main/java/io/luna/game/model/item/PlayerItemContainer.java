package io.luna.game.model.item;

/**
 * A player's backpack or worn items, with a cached mask of the god alignments present in its slots.
 *
 * @author lare96
 */
public abstract class PlayerItemContainer extends ItemContainer {

    private int godAlignmentMask;

    protected PlayerItemContainer(int capacity, StackPolicy policy, int primaryWidget) {
        super(capacity, policy, primaryWidget);
    }

    /**
     * Returns the combined alignment bits for the equipment in this container.
     */
    public final int getGodAlignmentMask() {
        return godAlignmentMask;
    }

    /**
     * Checks whether this container holds any equipment associated with the given god.
     */
    public final boolean hasGodEquipment(GodAlignment alignment) {
        return (godAlignmentMask & alignment.mask()) != 0;
    }

    @Override
    protected final void onSlotReplaced(Item oldItem, Item newItem) {
        int oldMask = GodAlignment.maskFor(oldItem);
        int newMask = GodAlignment.maskFor(newItem);
        if (oldMask == newMask) {
            return;
        }
        if ((oldMask & ~newMask) != 0) {
            // Another piece may still supply an alignment that this slot lost.
            onContentsReplaced();
        } else {
            godAlignmentMask |= newMask;
        }
    }

    @Override
    protected final void onContentsReplaced() {
        int mask = 0;
        for (int index = 0; index < capacity(); index++) {
            mask |= GodAlignment.maskFor(get(index));
        }
        godAlignmentMask = mask;
    }
}
