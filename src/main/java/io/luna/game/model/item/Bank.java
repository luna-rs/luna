package io.luna.game.model.item;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Multiset;
import com.google.common.collect.Multiset.Entry;
import engine.bot.gear.BotItemTracker;
import engine.trade.TradeInventoryKt;
import io.luna.game.model.def.ItemDefinition;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.overlay.InventoryOverlayInterface;
import io.luna.game.model.mob.overlay.StandardInterface;
import io.luna.game.model.mob.varp.PersistentVarp;
import io.luna.net.msg.out.WidgetIndexedItemsMessageWriter;
import io.luna.net.msg.out.WidgetItemsMessageWriter;
import io.luna.net.msg.out.WidgetTextMessageWriter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * An {@link ItemContainer} implementation representing a {@link Player}'s bank.
 * <p>
 * The bank is a large, stack-always container (size 352) backed by the bank interface widget {@code 5382}. It supports:
 * <ul>
 *     <li>opening/closing the banking overlay UI</li>
 *     <li>depositing items from inventory into the bank</li>
 *     <li>withdrawing items from the bank into inventory, optionally as notes</li>
 * </ul>
 * <p>
 * <b>Note handling:</b>
 * <ul>
 *     <li>Deposits normalize noted items into their unnoted id (so banks store the "real" item).</li>
 *     <li>Withdrawals may convert to noted form when {@link PersistentVarp#WITHDRAW_AS_NOTE} is enabled and the item has
 *     a valid noted id.</li>
 * </ul>
 * <p>
 * <b>UI updates:</b> The bank and inventory are refreshed when opening and when the underlying container changes.
 * <p>
 * <b>Tabs and placeholders:</b> Every slot from the first up to the last used one holds an entry: an item, or a
 * placeholder that keeps a withdrawn item's slot. Entries have no gaps between them; a removal that empties a slot
 * moves the entries after it up, as in the newer game, unless a withdrawal leaves a placeholder there. Tabs 1 to 9 are
 * runs of entries from the first slot on, one after the other, and the entries after the last tab are in no tab (the
 * main tab shows every entry). Placeholders count towards the bank's capacity, are refilled by a deposit of their
 * item, and are not items: every item query of {@link ItemContainer} ignores them. A bank filler is a placeholder of
 * no item ({@link #FILLER}): it keeps its slot and takes bank space until it is cleared, and no deposit fills it. The
 * client reads the tab layout from {@link #LAYOUT_WIDGET} and shows a tab by picking its slots out of the whole bank, so
 * every message keeps using real bank slots.
 *
 * @author lare96
 */
public final class Bank extends ItemContainer {

    /**
     * The number of slots in a bank.
     */
    public static final int CAPACITY = 352;

    /**
     * The most tabs a bank can have besides the main tab, as in the newer game.
     */
    public static final int MAX_TABS = 9;

    /**
     * The item container the client reads the tab layout from. No cache interface has it, so it is only sent to clients
     * that said they draw bank tabs ({@link #setLayoutClient()}). Slots 0 to 8 hold the size of tabs 1 to 9 as their
     * amount, slot 9 holds 1 while withdrawals leave placeholders, and slot 10 the tab the player looks at, which
     * changes when tabs close and the ones after them move down.
     */
    public static final int LAYOUT_WIDGET = 20048;

    /**
     * An arrange message for the bank whose target slot is this or above moves the dragged entry to a tab instead: this
     * plus 0 is the main tab, plus 1 to 9 a tab, and plus {@link #NEW_TAB} a new tab. A target of this plus
     * {@link #RELEASE_TARGET} releases the placeholder in the source slot. A source slot of this plus a tab with a target
     * of exactly this moves the whole tab to the main tab.
     */
    public static final int TAB_TARGET = 1000;

    /**
     * The tab number of a drag onto the new tab slot, see {@link #TAB_TARGET}.
     */
    public static final int NEW_TAB = 10;

    /**
     * The target of a placeholder's "Release" option, see {@link #TAB_TARGET}. It is not a withdrawal, so a withdrawal
     * click that arrives after its slot turned into a placeholder never releases it.
     */
    public static final int RELEASE_TARGET = 11;

    /**
     * The placeholder of a slot that holds a bank filler. Fillers are released like placeholders, one by one with
     * {@link #RELEASE_TARGET} or all at once with {@link #clearFillers()}.
     */
    public static final int FILLER = -2;

    /**
     * The item id a bank filler is shown as, with an amount of 0. No item has it, so fillers are only sent to clients
     * that draw bank tabs ({@link #setLayoutClient()}), which know it; other clients see an empty slot.
     */
    public static final int FILLER_DISPLAY_ID = 65534;

    /**
     * One entry of the bank layout while it is changed: an item, or a placeholder, and its tab (0 for none).
     */
    private static final class LayoutEntry {
        private Item item;
        private int placeholder;
        private int tab;

        private LayoutEntry(Item item, int placeholder, int tab) {
            this.item = item;
            this.placeholder = placeholder;
            this.tab = tab;
        }
    }

    /**
     * Sends the bank's slot changes to the client while the bank is open, with placeholders shown as their item with an
     * amount of 0, followed by the tab layout when it changed.
     */
    private final class BankRefresh implements ItemContainerListener {

        /**
         * The slots changed since the last message.
         */
        private final BitSet dirty = new BitSet(CAPACITY);

        @Override
        public void onSingleUpdate(int index, ItemContainer items, Item oldItem, Item newItem) {
            dirty.set(index);
            flush();
        }

        @Override
        public void onBulkUpdate(int index, ItemContainer items, Item oldItem, Item newItem) {
            dirty.set(index);
        }

        @Override
        public void onBulkUpdateCompleted(ItemContainer items) {
            flush();
        }

        @Override
        public void onCapacityExceeded(ItemContainer items) {
            player.sendMessage("You do not have enough bank space to deposit that.");
        }

        /**
         * Marks a slot whose placeholder changed, which fires no container event of its own.
         */
        private void mark(int index) {
            dirty.set(index);
        }

        private void flush() {
            if (!isOpen()) {
                // opening sends the whole bank
                dirty.clear();
                return;
            }
            if (!dirty.isEmpty()) {
                List<IndexedItem> updates = new ArrayList<>(dirty.cardinality());
                for (int index = dirty.nextSetBit(0); index >= 0; index = dirty.nextSetBit(index + 1)) {
                    updates.add(displayItem(index));
                }
                dirty.clear();
                player.queue(new WidgetIndexedItemsMessageWriter(getPrimaryWidget(), updates));
            }
            sendLayout(false);
        }
    }

    /**
     * The overlay interface shown when the player opens the bank.
     * <p>
     * This is an {@link InventoryOverlayInterface} which shows the bank interface (primary) and an inventory overlay.
     * When the overlay is closed, the inventory secondary widget is cleared.
     */
    public final class BankInterface extends InventoryOverlayInterface {

        /**
         * Creates a new {@link BankInterface}.
         * <p>
         * {@code 5292} is the bank interface id and {@code 5063} is the inventory overlay component.
         */
        public BankInterface() {
            super(5292, 5063);
        }

        @Override
        public void onClose(Player player) {
            inventory.clearSecondaryWidget();
        }
    }

    /**
     * A "bank-like" interface that reuses the bank widget layout to display an arbitrary list of items.
     * <p>
     * This is useful for any UI that wants the familiar bank view (scrollable item grid), without binding to the
     * player's actual bank contents. Implementations provide their own item list via {@link #buildDisplayItems(Player)}.
     * <p>
     * <b>Item reduction:</b> The list is reduced into stacked entries by id prior to display (all identical ids are
     * combined by summing amounts). This is done using a {@link Multiset}.
     * <p>
     * <b>UI text:</b> Several header widgets are cleared on open, a custom title is written, and the default bank texts
     * are restored on close.
     */
    public static abstract class DynamicBankInterface extends StandardInterface {

        /**
         * The widgets whose text should be cleared when this interface opens.
         */
        private static final ImmutableList<WidgetTextMessageWriter> CLEAR_WIDGETS = ImmutableList.of(
                new WidgetTextMessageWriter("", 5388),
                new WidgetTextMessageWriter("", 5389),
                new WidgetTextMessageWriter("", 5390),
                new WidgetTextMessageWriter("", 5391),
                new WidgetTextMessageWriter("", 8132),
                new WidgetTextMessageWriter("", 8133));

        /**
         * The title displayed in the bank header widget.
         */
        private final String title;

        /**
         * Creates a new {@link DynamicBankInterface} using the standard bank interface id.
         *
         * @param title The header title to display (widget {@code 5383}).
         */
        public DynamicBankInterface(String title) {
            super(5292);
            this.title = title;
        }

        /**
         * Builds the list of items that will be displayed in the bank item grid.
         * <p>
         * The returned list will be mutated by {@link #onOpen(Player)} to reduce/stack identical ids.
         *
         * @param player The player opening the interface.
         * @return A mutable list of items to display.
         */
        public abstract ArrayList<Item> buildDisplayItems(Player player);

        @Override
        public void onOpen(Player player) {
            ArrayList<Item> displayItems = buildDisplayItems(player);

            /*
             * Reduce the list into stacked id to totalAmount entries.
             */
            Multiset<Integer> reduceItems = HashMultiset.create();
            Iterator<Item> displayItemsIterator = displayItems.iterator();
            while (displayItemsIterator.hasNext()) {
                Item item = displayItemsIterator.next();
                if (item == null || item.getAmount() == 0) {
                    continue;
                }
                reduceItems.add(item.getId(), item.getAmount());
                displayItemsIterator.remove();
            }

            for (Entry<Integer> entry : reduceItems.entrySet()) {
                int count = entry.getCount();
                displayItems.add(new Item(entry.getElement(), count));
            }

            player.queue(new WidgetItemsMessageWriter(5382, displayItems));
            CLEAR_WIDGETS.forEach(player::queue);
            player.sendText(title, 5383);
        }

        @Override
        public void onClose(Player player) {
            /*
             * Restore default bank header labels.
             */
            player.sendText("The Bank of Runescape", 5383);
            player.sendText("Withdraw as:", 5388);
            player.sendText("Item", 5389);
            player.sendText("Rearrange mode:", 5390);
            player.sendText("Note", 5391);
            player.sendText("Insert", 8132);
            player.sendText("Swap", 8133);
        }
    }

    /**
     * The owning player.
     */
    private final Player player;

    /**
     * Decides whether a player's bank may open now. Content such as the Bank PIN replaces it, and opens its own
     * interface instead when it refuses.
     */
    private static Predicate<Player> openCheck = player -> true;

    /**
     * Sets the check every bank opening has to pass.
     *
     * @param check The new check.
     */
    public static void setOpenCheck(Predicate<Player> check) {
        openCheck = check;
    }

    /**
     * The player's inventory.
     */
    private final Inventory inventory;

    /**
     * The overlay interface instance used for banking.
     */
    private final BankInterface bankInterface = new BankInterface();

    /**
     * Keeps the bank interface in sync when the container changes.
     */
    private final BankRefresh refresh = new BankRefresh();

    /**
     * The item id of the placeholder in each slot, or -1. A slot that holds an item holds no placeholder.
     */
    private final int[] placeholders = new int[CAPACITY];

    /**
     * The number of placeholders, which count towards the bank's capacity.
     */
    private int placeholderCount;

    /**
     * The number of entries in each of tabs 1 to 9. The tabs in use come first, so the first 0 ends them.
     */
    private final int[] tabSizes = new int[MAX_TABS];

    /**
     * Whether a withdrawal that takes the whole stack leaves a placeholder.
     */
    private boolean placeholdersEnabled;

    /**
     * The tab the player looks at, where new items go while the bank is open (0 for the main tab). Not saved.
     */
    private int viewTab;

    /**
     * Whether the player's client draws bank tabs, and so reads {@link #LAYOUT_WIDGET}. Not saved.
     */
    private boolean layoutClient;

    /**
     * The tab layout last sent to the client, or {@code null} to send it again.
     */
    private int[] sentLayout;

    /**
     * Set while a withdrawal removes its items, so a slot it empties keeps a placeholder.
     */
    private boolean leavePlaceholders;

    /**
     * Creates a new {@link Bank}.
     *
     * @param player The owning player.
     */
    public Bank(Player player) {
        super(CAPACITY, StackPolicy.ALWAYS, 5382);
        this.player = player;
        inventory = player.getInventory();
        Arrays.fill(placeholders, -1);
        setListeners(refresh, new BotItemTracker(player));
    }

    /**
     * Creates a detached copy for {@link #workingCopy()}. It has no listeners and is never open, so changing it sends
     * nothing to the client.
     *
     * @param source The bank to copy.
     */
    private Bank(Bank source) {
        super(CAPACITY, StackPolicy.ALWAYS, source.getPrimaryWidget());
        player = source.player;
        inventory = source.inventory;
        Arrays.fill(placeholders, -1);
    }

    /**
     * Returns a working copy that keeps the placeholders and tabs, so it adds and removes items as the bank does: a new
     * item fills its placeholder or becomes an entry at the end of the bank, placeholders count towards its capacity,
     * and a removal closes its gap. Installing the copy with {@link #replaceContents} brings the layout back.
     */
    @Override
    public Bank workingCopy() {
        Bank copy = new Bank(this);
        copy.installContents(this);
        return copy;
    }

    /**
     * Copies the slots, and the placeholders, tabs and viewed tab when {@code prepared} is a bank, marking the slots
     * whose placeholder changed so the client gets them with the next update.
     */
    @Override
    protected void installContents(ItemContainer prepared) {
        super.installContents(prepared);
        if (prepared instanceof Bank bank) {
            for (int index = 0; index < CAPACITY; index++) {
                if (placeholders[index] != bank.placeholders[index]) {
                    placeholders[index] = bank.placeholders[index];
                    refresh.mark(index);
                }
            }
            placeholderCount = bank.placeholderCount;
            System.arraycopy(bank.tabSizes, 0, tabSizes, 0, MAX_TABS);
            viewTab = bank.viewTab;
        }
    }

    /**
     * Adds an item. One that stacks with an item in the bank joins that stack. Otherwise it fills its placeholder, or
     * becomes a new entry: at the end of the tab the player looks at while the bank is open, or at the end of the
     * bank. {@code preferredIndex} is ignored, as it always was for the bank's stacks.
     */
    @Override
    public boolean add(int preferredIndex, Item item) {
        Item unnoted = toUnnoted(item);
        if (!unnoted.isDynamic() && stackIndex(unnoted.getId()) != -1) {
            return super.add(preferredIndex, unnoted);
        }
        // dynamic items never stack, so each one takes its own entry
        int copies = unnoted.isDynamic() ? unnoted.getAmount() : 1;
        int placed = 0;
        startBulkUpdate();
        try {
            List<LayoutEntry> entries = entries();
            while (placed < copies && place(entries, unnoted.isDynamic() ? unnoted.withAmount(1) : unnoted)) {
                placed++;
            }
            if (placed > 0) {
                commit(entries);
            }
        } finally {
            finishBulkUpdate();
        }
        if (placed == 0 && copies > 0) {
            onCapacityExceeded();
            return false;
        }
        return true;
    }

    @Override
    public boolean remove(int preferredIndex, Item item) {
        Item unnoted = toUnnoted(item);
        return settleAfter(() -> super.remove(preferredIndex, unnoted));
    }

    @Override
    public boolean removeFromIndex(int index, Item item) {
        return settleAfter(() -> super.removeFromIndex(index, item));
    }

    /**
     * Closes the gaps between entries, keeping placeholders and tabs.
     */
    @Override
    public void clearSpaces() {
        normalize();
    }

    /**
     * The free slots: slots that hold neither an item nor a placeholder.
     */
    @Override
    public int computeRemainingSize() {
        return Math.max(0, super.computeRemainingSize() - placeholderCount);
    }

    /**
     * The slots {@code item} needs. An item with a placeholder and no stack fills the placeholder, so it needs none.
     */
    @Override
    public int computeSpaceFor(Item item) {
        Item unnoted = toUnnoted(item);
        if (!unnoted.isDynamic() && stackIndex(unnoted.getId()) == -1 && placeholderIndex(unnoted.getId()) != -1) {
            return 0;
        }
        // the bank stores items unnoted, so a noted item joins the unnoted stack
        return super.computeSpaceFor(unnoted);
    }

    /**
     * How much of {@code item} fits. An item with a placeholder and no stack fills the placeholder, so all of it fits.
     */
    @Override
    public int computeAddableAmount(Item item) {
        Item unnoted = toUnnoted(item);
        if (!unnoted.isDynamic() && stackIndex(unnoted.getId()) == -1 && placeholderIndex(unnoted.getId()) != -1) {
            return unnoted.getAmount();
        }
        return super.computeAddableAmount(unnoted);
    }

    /**
     * Opens the bank overlay interface if it is not already open.
     * <p>
     * This method temporarily stops container event dispatch while it prepares the UI state, then restarts events.
     * The open sequence:
     * <ul>
     *     <li>while bot scripts drive the player, resets the withdraw-as-note varp to "item", since they set it per
     *     session and expect each session to start from "item"; a player keeps the choice, as in the newer game</li>
     *     <li>resets the viewed tab to the main tab</li>
     *     <li>closes the gaps between entries</li>
     *     <li>renders inventory as a secondary widget on the bank interface</li>
     *     <li>refreshes both inventory overlay and bank item grid, then sends the bank fillers to a client that draws
     *     tabs</li>
     *     <li>opens the overlay, then sends the tab layout to a client that draws tabs</li>
     *     <li>claims a pending trade refund into the inventory, then the bank</li>
     * </ul>
     * Nothing opens if the player fails the open check set by {@link #setOpenCheck(Predicate)}.
     */
    public void open() {
        if (!isOpen() && openCheck.test(player)) {
            stopEvents();
            try {
                if (player.isBot() || player instanceof Bot bot && bot.isAutomationActive()) {
                    player.getVarpManager().setAndSendValue(PersistentVarp.WITHDRAW_AS_NOTE, 0);
                }

                viewTab = 0;
                normalize();
                inventory.setSecondaryWidget(5064);
                inventory.updateSecondaryWidget(player);
                player.queue(new WidgetItemsMessageWriter(getPrimaryWidget(), displayItems()));
                sendFillers();
                refresh.dirty.clear();

                player.getOverlays().open(bankInterface);
            } finally {
                startEvents();
            }
            sendLayout(true);
            if (isOpen()) {
                TradeInventoryKt.claimTradeRefund(player, true);
            }
        }
    }

    /**
     * Deposits an item from inventory into the bank.
     *
     * @param inventoryIndex The inventory slot index.
     * @param amount The requested deposit amount.
     * @return {@code true} if the deposit succeeded.
     */
    public boolean deposit(int inventoryIndex, int amount) {
        DepositResult result = depositFromInventory(inventoryIndex, amount);
        if (result == DepositResult.NO_SPACE) {
            onCapacityExceeded();
        }
        return result == DepositResult.DEPOSITED;
    }

    /**
     * Deposits every item in the inventory, as the bank's "Deposit inventory" button does. Items that do not fit stay
     * in the inventory, and the bank space message is sent once.
     *
     * @return {@code true} if anything was deposited.
     */
    public boolean depositInventory() {
        boolean deposited = false;
        boolean full = false;
        startBulkUpdate();
        inventory.startBulkUpdate();
        try {
            for (int index = 0; index < inventory.capacity(); index++) {
                Item item = inventory.get(index);
                if (item == null) {
                    continue;
                }
                DepositResult result = depositFromInventory(index, item.getAmount());
                deposited |= result == DepositResult.DEPOSITED;
                full |= result == DepositResult.NO_SPACE;
            }
        } finally {
            inventory.finishBulkUpdate();
            finishBulkUpdate();
        }
        if (full) {
            onCapacityExceeded();
        }
        return deposited;
    }

    /**
     * Deposits every worn item, as the bank's "Deposit worn items" button does. Items that do not fit stay worn, and
     * the bank space message is sent once.
     *
     * @return {@code true} if anything was deposited.
     */
    public boolean depositEquipment() {
        Equipment equipment = player.getEquipment();
        boolean deposited = false;
        boolean full = false;
        startBulkUpdate();
        equipment.startBulkUpdate();
        try {
            for (int index = 0; index < equipment.capacity(); index++) {
                Item item = equipment.get(index);
                if (item == null) {
                    continue;
                }
                if (!hasSpaceFor(toUnnoted(item))) {
                    full = true;
                } else if (add(item)) {
                    equipment.set(index, null);
                    deposited = true;
                }
            }
        } finally {
            equipment.finishBulkUpdate();
            finishBulkUpdate();
        }
        if (full) {
            onCapacityExceeded();
        }
        return deposited;
    }

    /**
     * The outcome of moving one inventory slot into the bank.
     */
    private enum DepositResult {
        DEPOSITED,
        NO_SPACE,
        NOT_DEPOSITED
    }

    /**
     * Moves up to {@code amount} of the item at {@code inventoryIndex} into the bank, without reporting a full bank.
     *
     * @param inventoryIndex The inventory slot index.
     * @param amount The requested deposit amount.
     * @return What happened.
     */
    private DepositResult depositFromInventory(int inventoryIndex, int amount) {
        if (inventoryIndex < 0 || inventoryIndex >= inventory.capacity()) {
            return DepositResult.NOT_DEPOSITED;
        }
        Item item = inventory.get(inventoryIndex);
        if (item == null || amount < 1) {
            return DepositResult.NOT_DEPOSITED;
        }

        /*
         * Clamp to the actual amount present in inventory (by the inventory item id). Dynamic copies aren't counted:
         * one is only deposited when its own slot is picked, and then alone.
         */
        int existingAmount = inventory.computeNonDynamicAmountForId(item.getId());
        amount = Math.min(amount, existingAmount);

        /*
         * Remove what the player actually has (original id).
         */
        if (item instanceof DynamicItem) {
            item = item.withAmount(1);
        } else {
            item = item.withAmount(amount);
        }

        /*
         * Convert to unnoted id for bank storage.
         */
        int unnotedId = item.getItemDef().getUnnotedId().orElse(item.getId());
        Item unnotedItem = item.withId(unnotedId);

        if (!hasSpaceFor(unnotedItem)) {
            return DepositResult.NO_SPACE;
        }

        if (inventory.removeFromIndex(inventoryIndex, item) && add(unnotedItem)) {
            return DepositResult.DEPOSITED;
        }
        return DepositResult.NOT_DEPOSITED;
    }

    /**
     * Withdraws an item from the bank into the inventory.
     *
     * @param bankIndex The bank slot index.
     * @param amount The requested withdraw amount.
     * @return {@code true} if the withdrawal succeeded.
     */
    public boolean withdraw(int bankIndex, int amount) {
        if (bankIndex < 0 || bankIndex >= capacity()) {
            return false;
        }
        Item item = get(bankIndex);
        if (item == null) {
            return false;
        }
        if (amount < 1) {
            return false;
        }

        int id = item.getId();
        int existingAmount = item.getAmount();
        int remaining = inventory.computeRemainingSize();
        amount = Math.min(amount, existingAmount);

        if (player.getVarpManager().getValue(PersistentVarp.WITHDRAW_AS_NOTE) == 1) {
            OptionalInt noted = item.getItemDef().getNotedId();
            if (noted.isPresent() && !item.isDynamic()) {
                id = noted.getAsInt();
            } else {
                player.sendMessage("This item cannot be withdrawn as a note.");
            }
        }

        /*
         * For non-stackables, limit the withdraw amount by remaining slots and ensure enough inventory space.
         */
        ItemDefinition withdrawItemDef = ItemDefinition.ALL.retrieve(id);
        if (!withdrawItemDef.isStackable()) {
            if (remaining == 0) {
                inventory.onCapacityExceeded();
                return false;
            }
            amount = Math.min(amount, remaining);
        }

        // An existing stack can overflow even when the inventory has free slots.
        Item withdrawnItem = item.withId(id).withAmount(amount);
        if (!inventory.hasSpaceFor(withdrawnItem)) {
            inventory.onCapacityExceeded();
            return false;
        }

        item = item.withAmount(amount);
        boolean removed;
        leavePlaceholders = placeholdersEnabled;
        try {
            removed = remove(bankIndex, item);
        } finally {
            leavePlaceholders = false;
        }
        if (removed) {
            return inventory.add(withdrawnItem);
        }
        return false;
    }

    /**
     * Rearranges two entries, as dragging one onto the other does. Insert mode moves the dragged entry into the target
     * slot and into the target's tab, shifting the entries between; swap mode swaps the two, which keep the tabs of
     * their slots. A target of {@link #TAB_TARGET} or above moves the entry to a tab instead.
     *
     * @param fromIndex The dragged slot, or {@link #TAB_TARGET} plus a tab to move the whole tab to the main tab.
     * @param toIndex The slot it was dropped on, or {@link #TAB_TARGET} plus a tab.
     * @param insert {@code true} for insert mode, {@code false} for swap mode.
     * @return {@code true} if anything moved.
     */
    public boolean arrange(int fromIndex, int toIndex, boolean insert) {
        if (fromIndex >= TAB_TARGET) {
            return toIndex == TAB_TARGET && collapseTab(fromIndex - TAB_TARGET);
        }
        if (toIndex == TAB_TARGET + RELEASE_TARGET) {
            return releasePlaceholder(fromIndex);
        }
        if (toIndex >= TAB_TARGET) {
            return moveToTab(fromIndex, toIndex - TAB_TARGET);
        }
        normalize();
        List<LayoutEntry> entries = entries();
        if (fromIndex < 0 || toIndex < 0 || fromIndex >= entries.size() || toIndex >= entries.size()
                || fromIndex == toIndex) {
            // the client already moved the item on its side, for example into an empty slot; show it the bank again
            resend(fromIndex, toIndex);
            return false;
        }
        if (insert) {
            LayoutEntry moved = entries.remove(fromIndex);
            moved.tab = entries.get(toIndex > fromIndex ? toIndex - 1 : toIndex).tab;
            entries.add(toIndex, moved);
        } else {
            LayoutEntry first = entries.get(fromIndex);
            LayoutEntry second = entries.get(toIndex);
            int tab = first.tab;
            first.tab = second.tab;
            second.tab = tab;
            entries.set(fromIndex, second);
            entries.set(toIndex, first);
        }
        change(entries);
        return true;
    }

    /**
     * Moves an entry to the end of a tab, as dropping it on the tab does. Tabs left empty close, and the tabs after them
     * move down.
     *
     * @param index The entry's slot.
     * @param tab 0 for the main tab (no tab), 1 to 9 for a tab, or {@link #NEW_TAB} for a new tab after the last one.
     * @return {@code true} if the entry moved.
     */
    public boolean moveToTab(int index, int tab) {
        normalize();
        List<LayoutEntry> entries = entries();
        int tabs = tabCount();
        if (index < 0 || index >= entries.size() || tab < 0 || tab > NEW_TAB || tab != NEW_TAB && tab > tabs) {
            return false;
        }
        if (tab == NEW_TAB) {
            if (tabs == MAX_TABS) {
                player.sendMessage("You cannot have more than " + MAX_TABS + " bank tabs.");
                return false;
            }
            tab = tabs + 1;
        }
        LayoutEntry moved = entries.get(index);
        if (moved.tab == tab) {
            return false;
        }
        entries.remove(index);
        moved.tab = tab;
        entries.add(endOf(entries, tab), moved);
        change(entries);
        return true;
    }

    /**
     * Moves every entry of a tab to the main tab, where they come first, and closes the tab.
     *
     * @param tab The tab, 1 to 9.
     * @return {@code true} if the tab existed.
     */
    public boolean collapseTab(int tab) {
        if (tab < 1 || tab > tabCount()) {
            return false;
        }
        normalize();
        List<LayoutEntry> entries = entries();
        for (LayoutEntry entry : entries) {
            if (entry.tab == tab) {
                entry.tab = 0;
            }
        }
        change(entries);
        return true;
    }

    /**
     * Finds the slot a click on a slot was meant for: the slot itself while it still shows {@code itemId}, or else the
     * bank's one stack or placeholder of that item, which a removal since the click may have moved up. Dynamic items
     * are only found in their own slot.
     *
     * @param index The slot the client sent.
     * @param itemId The item the client showed in it.
     * @return The slot, or -1 if the item is gone.
     */
    public int slotOf(int index, int itemId) {
        if (index >= 0 && index < capacity()) {
            Item item = get(index);
            if ((item != null ? item.getId() : placeholders[index]) == itemId) {
                return index;
            }
        }
        int stack = stackIndex(itemId);
        return stack != -1 ? stack : placeholderIndex(itemId);
    }

    /**
     * Removes every item, placeholder and filler, and so every tab.
     */
    public void empty() {
        startBulkUpdate();
        try {
            clear();
            releasePlaceholders();
            clearFillers();
            normalize();
        } finally {
            finishBulkUpdate();
        }
    }

    /**
     * Removes the placeholder or filler in a slot, closing its gap.
     *
     * @param index The slot.
     * @return {@code true} if the slot held a placeholder or a filler.
     */
    public boolean releasePlaceholder(int index) {
        if (!isPlaceholder(index)) {
            return false;
        }
        placeholders[index] = -1;
        refresh.mark(index);
        normalize();
        return true;
    }

    /**
     * Removes every placeholder, keeping the fillers.
     *
     * @return The number removed.
     */
    public int releasePlaceholders() {
        return releaseWhere(placeholder -> placeholder != FILLER);
    }

    /**
     * Removes every filler.
     *
     * @return The number removed.
     */
    public int clearFillers() {
        return releaseWhere(placeholder -> placeholder == FILLER);
    }

    /**
     * Adds fillers at the end of the tab the player looks at while the bank is open, or at the end of the bank, as many
     * as there is room for.
     *
     * @param count How many to add.
     * @return The number added.
     */
    public int addFillers(int count) {
        List<LayoutEntry> entries = entries();
        int tab = isOpen() && viewTab >= 1 && viewTab <= tabCount() ? viewTab : 0;
        int added = 0;
        while (added < count && entries.size() < capacity()) {
            entries.add(endOf(entries, tab), new LayoutEntry(null, FILLER, tab));
            added++;
        }
        if (added > 0) {
            change(entries);
        }
        return added;
    }

    /**
     * @param index A slot.
     * @return {@code true} if the slot holds a filler.
     */
    public boolean isFiller(int index) {
        return isPlaceholder(index) && placeholders[index] == FILLER;
    }

    /**
     * Removes the placeholders that {@code release} picks, closing their gaps.
     *
     * @return The number removed.
     */
    private int releaseWhere(IntPredicate release) {
        int released = 0;
        for (int index = 0; index < capacity(); index++) {
            if (placeholders[index] != -1 && release.test(placeholders[index])) {
                placeholders[index] = -1;
                refresh.mark(index);
                released++;
            }
        }
        if (released > 0) {
            normalize();
        }
        return released;
    }

    /**
     * Turns placeholders on or off. Turning them off keeps the placeholders already in the bank.
     */
    public void togglePlaceholders() {
        placeholdersEnabled = !placeholdersEnabled;
        sendLayout(false);
    }

    /**
     * @return {@code true} if a withdrawal of a whole stack leaves a placeholder.
     */
    public boolean isPlaceholdersEnabled() {
        return placeholdersEnabled;
    }

    /**
     * @param index A slot.
     * @return {@code true} if the slot holds a placeholder or a filler.
     */
    public boolean isPlaceholder(int index) {
        return index >= 0 && index < capacity() && get(index) == null && placeholders[index] != -1;
    }

    /**
     * @param index A slot.
     * @return The item id of the placeholder in the slot, {@link #FILLER} for a filler, or -1.
     */
    public int placeholderId(int index) {
        return isPlaceholder(index) ? placeholders[index] : -1;
    }

    /**
     * @return The number of placeholders and fillers.
     */
    public int placeholderCount() {
        return placeholderCount;
    }

    /**
     * @return The number of tabs besides the main tab.
     */
    public int tabCount() {
        int tabs = 0;
        while (tabs < MAX_TABS && tabSizes[tabs] > 0) {
            tabs++;
        }
        return tabs;
    }

    /**
     * @param tab A tab, 1 to 9.
     * @return The number of entries in it.
     */
    public int tabSize(int tab) {
        return tab >= 1 && tab <= MAX_TABS ? tabSizes[tab - 1] : 0;
    }

    /**
     * @param index A slot.
     * @return The tab the slot belongs to, or 0 for the main tab.
     */
    public int tabOf(int index) {
        int end = 0;
        for (int tab = 1; tab <= MAX_TABS; tab++) {
            end += tabSizes[tab - 1];
            if (index < end) {
                return tab;
            }
        }
        return 0;
    }

    /**
     * Sets the tab the player looks at, where new items go while the bank is open.
     *
     * @param tab 0 for the main tab, or 1 to 9. A tab that does not exist selects the main tab.
     */
    public void setViewTab(int tab) {
        viewTab = tab >= 1 && tab <= tabCount() ? tab : 0;
        sendLayout(false);
    }

    /**
     * @return The tab the player looks at, 0 for the main tab.
     */
    public int getViewTab() {
        return viewTab;
    }

    /**
     * Records that the player's client draws bank tabs, and sends it the layout if the bank is open.
     */
    public void setLayoutClient() {
        layoutClient = true;
        sendLayout(true);
        if (isOpen()) {
            sendFillers();
        }
    }

    /**
     * @return The size of each tab in use, for saving, or {@code null} when there are none.
     */
    public int[] saveTabs() {
        int tabs = tabCount();
        return tabs == 0 ? null : Arrays.copyOf(tabSizes, tabs);
    }

    /**
     * @return The slot and item id of each placeholder, for saving, or {@code null} when there are none.
     */
    public int[][] savePlaceholders() {
        if (placeholderCount == 0) {
            return null;
        }
        List<int[]> saved = new ArrayList<>(placeholderCount);
        for (int index = 0; index < capacity(); index++) {
            if (isPlaceholder(index)) {
                saved.add(new int[]{index, placeholders[index]});
            }
        }
        return saved.toArray(new int[0][]);
    }

    /**
     * Restores the tabs and placeholders saved with {@link #saveTabs()} and {@link #savePlaceholders()}, after the items
     * were loaded. Saves from before tabs and placeholders pass {@code null} and keep the bank as it was.
     *
     * @param tabs The size of each tab, or {@code null}.
     * @param savedPlaceholders The slot and item id of each placeholder, or {@code null}.
     * @param enabled Whether withdrawals leave placeholders.
     */
    public void loadLayout(int[] tabs, int[][] savedPlaceholders, boolean enabled) {
        placeholdersEnabled = enabled;
        Arrays.fill(tabSizes, 0);
        Arrays.fill(placeholders, -1);
        if (tabs == null && savedPlaceholders == null) {
            placeholderCount = 0;
            return;
        }
        if (tabs != null) {
            for (int tab = 0; tab < Math.min(tabs.length, MAX_TABS); tab++) {
                tabSizes[tab] = Math.max(0, tabs[tab]);
            }
        }
        if (savedPlaceholders != null) {
            for (int[] saved : savedPlaceholders) {
                if (saved != null && saved.length >= 2 && saved[0] >= 0 && saved[0] < capacity()
                        && get(saved[0]) == null && (saved[1] == FILLER || ItemDefinition.isIdValid(saved[1]))) {
                    placeholders[saved[0]] = saved[1];
                }
            }
        }
        boolean firing = isFiringEvents();
        stopEvents();
        try {
            commit(entries());
        } finally {
            if (firing) {
                startEvents();
            }
        }
    }

    /**
     * Closes the gaps between entries, drops placeholders whose item is back in the bank, and closes empty tabs.
     */
    private void normalize() {
        startBulkUpdate();
        try {
            commit(entries());
        } finally {
            finishBulkUpdate();
        }
    }

    /**
     * Runs a change that may empty slots, then leaves placeholders in them during a withdrawal and closes the gaps.
     */
    private boolean settleAfter(BooleanSupplier change) {
        Item[] before = toArray();
        startBulkUpdate();
        try {
            if (!change.getAsBoolean()) {
                return false;
            }
            if (leavePlaceholders) {
                for (int index = 0; index < before.length; index++) {
                    Item old = before[index];
                    if (old != null && !old.isDynamic() && get(index) == null) {
                        placeholders[index] = old.getId();
                        refresh.mark(index);
                    }
                }
            }
            commit(entries());
            return true;
        } finally {
            finishBulkUpdate();
        }
    }

    /**
     * Sends slots to the client again although nothing changed.
     */
    private void resend(int... indices) {
        startBulkUpdate();
        try {
            for (int index : indices) {
                if (index >= 0 && index < capacity()) {
                    refresh.mark(index);
                }
            }
        } finally {
            finishBulkUpdate();
        }
    }

    /**
     * Writes changed entries back in one update.
     */
    private void change(List<LayoutEntry> entries) {
        startBulkUpdate();
        try {
            commit(entries);
        } finally {
            finishBulkUpdate();
        }
    }

    /**
     * Reads the entries in slot order with their tabs, skipping empty slots, and dropping placeholders whose item is
     * back in the bank and repeated placeholders of one item. Every filler is kept.
     */
    private List<LayoutEntry> entries() {
        Set<Integer> stacked = new HashSet<>();
        for (int index = 0; index < capacity(); index++) {
            Item item = get(index);
            if (item != null && !item.isDynamic()) {
                stacked.add(item.getId());
            }
        }
        Set<Integer> held = new HashSet<>();
        List<LayoutEntry> entries = new ArrayList<>(size() + placeholderCount + 1);
        for (int index = 0; index < capacity(); index++) {
            Item item = get(index);
            int placeholder = item == null ? placeholders[index] : -1;
            if (placeholder != -1 && placeholder != FILLER
                    && (stacked.contains(placeholder) || !held.add(placeholder))) {
                placeholder = -1;
            }
            if (item != null || placeholder != -1) {
                entries.add(new LayoutEntry(item, placeholder, tabOf(index)));
            }
        }
        return entries;
    }

    /**
     * Places a new item: into its placeholder, or as a new entry at the end of the viewed tab while the bank is open,
     * or at the end of the bank.
     *
     * @return {@code false} if the bank is full.
     */
    private boolean place(List<LayoutEntry> entries, Item item) {
        if (!item.isDynamic()) {
            for (LayoutEntry entry : entries) {
                if (entry.item == null && entry.placeholder == item.getId()) {
                    entry.item = item;
                    entry.placeholder = -1;
                    return true;
                }
            }
        }
        if (entries.size() >= capacity()) {
            return false;
        }
        int tab = isOpen() && viewTab >= 1 && viewTab <= tabCount() ? viewTab : 0;
        entries.add(endOf(entries, tab), new LayoutEntry(item, -1, tab));
        return true;
    }

    /**
     * Writes the entries back to the slots in tab order, numbers the tabs that still hold entries from 1, and marks
     * the slots whose placeholder changed. Run inside a bulk update so the client gets one message.
     */
    private void commit(List<LayoutEntry> entries) {
        entries.sort(Comparator.comparingInt(entry -> order(entry.tab)));
        int[] renumbered = new int[MAX_TABS + 1];
        int tabs = 0;
        for (LayoutEntry entry : entries) {
            if (entry.tab != 0 && renumbered[entry.tab] == 0) {
                renumbered[entry.tab] = ++tabs;
            }
        }
        int[] sizes = new int[MAX_TABS];
        for (LayoutEntry entry : entries) {
            if (entry.tab != 0) {
                entry.tab = renumbered[entry.tab];
                sizes[entry.tab - 1]++;
            }
        }
        viewTab = renumbered[viewTab];
        int count = 0;
        for (int index = 0; index < capacity(); index++) {
            LayoutEntry entry = index < entries.size() ? entries.get(index) : null;
            Item item = entry == null ? null : entry.item;
            int placeholder = entry == null || item != null ? -1 : entry.placeholder;
            if (get(index) != item) {
                set(index, item);
            }
            if (placeholders[index] != placeholder) {
                placeholders[index] = placeholder;
                refresh.mark(index);
            }
            if (placeholder != -1) {
                count++;
            }
        }
        placeholderCount = count;
        System.arraycopy(sizes, 0, tabSizes, 0, MAX_TABS);
    }

    /**
     * Where a new entry of a tab goes: after the last entry of that tab, or where the tab would start.
     */
    private static int endOf(List<LayoutEntry> entries, int tab) {
        int index = 0;
        while (index < entries.size() && order(entries.get(index).tab) <= order(tab)) {
            index++;
        }
        return index;
    }

    /**
     * The position of a tab in the bank: tabs 1 to 9 in order, then the main tab.
     */
    private static int order(int tab) {
        return tab == 0 ? Integer.MAX_VALUE : tab;
    }

    /**
     * @return The slot of the non-dynamic stack of {@code id}, or -1.
     */
    private int stackIndex(int id) {
        for (int index = 0; index < capacity(); index++) {
            Item item = get(index);
            if (item != null && item.getId() == id && !item.isDynamic()) {
                return index;
            }
        }
        return -1;
    }

    /**
     * @return The slot of the placeholder of {@code id}, or -1.
     */
    private int placeholderIndex(int id) {
        for (int index = 0; index < capacity(); index++) {
            if (placeholders[index] == id && get(index) == null) {
                return index;
            }
        }
        return -1;
    }

    /**
     * What the client shows in a slot: the item, the placeholder's item with an amount of 0, a filler as
     * {@link #FILLER_DISPLAY_ID} with an amount of 0 to a client that draws tabs, or nothing.
     */
    private IndexedItem displayItem(int index) {
        Item item = get(index);
        if (item != null) {
            return new IndexedItem(index, item);
        }
        if (placeholders[index] == FILLER) {
            return new IndexedItem(index, layoutClient ? FILLER_DISPLAY_ID : -1, 0);
        }
        return new IndexedItem(index, placeholders[index], 0);
    }

    /**
     * What the client shows in every slot, see {@link #displayItem(int)}, with the fillers left empty: no item has the
     * id they are shown as, so {@link #sendFillers()} sends them after.
     */
    private Item[] displayItems() {
        Item[] display = toArray();
        for (int index = 0; index < display.length; index++) {
            if (display[index] == null && placeholders[index] >= 0) {
                display[index] = new Item(placeholders[index], 0);
            }
        }
        return display;
    }

    /**
     * Sends the fillers to a client that draws tabs, which the message of the whole bank showed as empty slots.
     */
    private void sendFillers() {
        if (!layoutClient) {
            return;
        }
        List<IndexedItem> fillers = new ArrayList<>();
        for (int index = 0; index < capacity(); index++) {
            if (isFiller(index)) {
                fillers.add(displayItem(index));
            }
        }
        if (!fillers.isEmpty()) {
            player.queue(new WidgetIndexedItemsMessageWriter(getPrimaryWidget(), fillers));
        }
    }

    /**
     * Sends the tab layout to a client that draws tabs, while the bank is open.
     *
     * @param force {@code true} to send it even if it did not change.
     */
    private void sendLayout(boolean force) {
        if (!layoutClient || !isOpen()) {
            return;
        }
        int[] layout = Arrays.copyOf(tabSizes, MAX_TABS + 2);
        layout[MAX_TABS] = placeholdersEnabled ? 1 : 0;
        layout[MAX_TABS + 1] = viewTab;
        if (!force && Arrays.equals(layout, sentLayout)) {
            return;
        }
        sentLayout = layout;
        IndexedItem[] slots = new IndexedItem[layout.length];
        for (int slot = 0; slot < layout.length; slot++) {
            slots[slot] = new IndexedItem(slot, -1, layout[slot]);
        }
        player.queue(new WidgetIndexedItemsMessageWriter(LAYOUT_WIDGET, slots));
    }

    /**
     * Returns {@code true} if the banking overlay interface is currently open.
     *
     * @return {@code true} if open.
     */
    public boolean isOpen() {
        return bankInterface.isOpen();
    }

    /**
     * Transforms the argued {@code item} into an unnoted {@link Item} if applicable, otherwise returns the argument
     * itself.
     */
    private Item toUnnoted(Item item) {
        ItemDefinition def = item.getItemDef();
        if (def.isNoted()) {
            return new Item(def.getUnnotedId().getAsInt(), item.getAmount());
        }
        return item;
    }
}
