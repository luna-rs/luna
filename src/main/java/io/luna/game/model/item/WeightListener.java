package io.luna.game.model.item;

import io.luna.game.model.mob.Player;

/**
 * An {@link ItemContainerListener} that maintains a {@link Player}'s carried weight as items are added, removed, or
 * replaced in an {@link ItemContainer}.
 * <p>
 * Weight updates are applied in two modes:
 * <ul>
 *     <li><b>Single update</b>: weight is updated immediately for the one changed slot.</li>
 *     <li><b>Bulk update</b>: weight deltas are accumulated and applied once when the bulk operation completes.</li>
 * </ul>
 * <p>
 * This approach avoids repeatedly calling {@link Player#setWeight(double, boolean)} during bulk inventory operations
 * while still keeping the final weight accurate.
 *
 * @author lare96
 */
public final class WeightListener implements ItemContainerListener {

    /**
     * The player whose weight is being tracked.
     */
    private final Player player;

    /**
     * Accumulated weight deltas recorded during a bulk update operation.
     */
    private double weightChange;

    /**
     * Creates a new {@link WeightListener}.
     *
     * @param player The player whose weight should be updated.
     */
    public WeightListener(Player player) {
        this.player = player;
    }

    @Override
    public void onSingleUpdate(int index, ItemContainer items, Item oldItem, Item newItem) {
        double change = computeWeightDifference(index, items, oldItem, newItem);
        player.setWeight(player.getWeight() + change, true);
    }

    @Override
    public void onBulkUpdate(int index, ItemContainer items, Item oldItem, Item newItem) {
        weightChange += computeWeightDifference(index, items, oldItem, newItem);
    }

    @Override
    public void onBulkUpdateCompleted(ItemContainer items) {
        player.setWeight(player.getWeight() + weightChange, true);
        weightChange = 0.0;
    }

    /**
     * Rebuilds weight on login so older saves pick up changes to item weights.
     */
    public static double totalWeight(Player player) {
        return containerWeight(player.getInventory()) + containerWeight(player.getEquipment());
    }

    private static double containerWeight(ItemContainer items) {
        double total = 0.0;
        for (int index = 0; index < items.capacity(); index++) {
            total += computeWeight(items.get(index), items instanceof Equipment && index == Equipment.BOOTS);
        }
        return total;
    }

    private static double computeWeightDifference(int index, ItemContainer items, Item oldItem, Item newItem) {
        boolean wornOnFeet = items instanceof Equipment && index == Equipment.BOOTS;
        return computeWeight(newItem, wornOnFeet) - computeWeight(oldItem, wornOnFeet);
    }

    /**
     * Returns an item's contribution in kilograms for inventory and pending trade saves.
     */
    public static double inventoryWeight(Item item) {
        return computeWeight(item, false);
    }

    private static double computeWeight(Item item, boolean wornOnFeet) {
        if (item == null) {
            return 0.0;
        }
        // Both Boots of lightness variants can occupy Luna's boots slot.
        if (item.getId() == 88 || item.getId() == 89) {
            return wornOnFeet ? -4.5 : 0.3;
        }
        return item.getItemDef().getWeight();
    }
}
