package io.luna.net.client;

import io.luna.game.event.Event;
import io.luna.game.event.impl.WidgetItemClickEvent;
import io.luna.game.model.def.WidgetDefinition;
import io.luna.game.model.item.IndexedItem;
import io.luna.game.model.item.Item;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.overlay.AbstractOverlay;
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex;
import io.luna.game.model.mob.overlay.OverlayType;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The interface roots and item selections sent by the server to this connection.
 * Mutated and consulted during game-thread packet processing.
 */
public final class ClientInterfaceState {

    private final Map<TabIndex, Integer> tabs = new EnumMap<>(TabIndex.class);
    private final Map<Integer, Map<Integer, Integer>> items = new HashMap<>();
    private final Set<Integer> hidden = new HashSet<>();
    private Set<Integer> components;
    private int main = -1;
    private int side = -1;
    private int dialogue = -1;
    private int walkable = -1;
    private boolean fullscreen;
    private int rejectedInputs;
    private long lastRejectionLog;

    private Event currentEvent;
    private AbstractOverlay prompt;
    private AbstractOverlay promptWindow;
    private WidgetItemClickEvent promptItem;

    public void openWindow(int root, int inventory, boolean fullScreen) {
        main = root;
        side = inventory;
        dialogue = -1;
        fullscreen = fullScreen;
        components = null;
        clearPrompt();
    }

    public void openDialogue(int root) {
        openWindow(-1, -1, false);
        dialogue = root;
    }

    public void closeWindows() {
        openWindow(-1, -1, false);
    }

    public void showWalkable(int root) {
        walkable = root;
        components = null;
    }

    public void setTab(TabIndex tab, int root) {
        tabs.put(tab, root);
        components = null;
    }

    /**
     * Returns whether the requested component belongs to an interface currently exposed by the server.
     */
    public boolean owns(int id) {
        if (id < 0) return false;
        if (components == null) {
            Set<Integer> active = new HashSet<>();
            addTree(active, main);
            addTree(active, side);
            addTree(active, dialogue);
            if (!fullscreen) {
                if (main < 0) addTree(active, walkable);
                if (side < 0) {
                    for (int root : tabs.values()) addTree(active, root);
                }
            }
            // These controls are injected by the desktop/browser client rather than read from the cache.
            if (main == 5292) {
                active.add(60000);
                active.add(60001);
            }
            if (!fullscreen && side < 0 && tabs.getOrDefault(TabIndex.SETTINGS, -1) == 904) active.add(45000);
            components = active;
        }
        return components.contains(id);
    }

    public boolean allowsButton(int id) {
        if (!owns(id)) return false;
        if (id == 60000 || id == 60001 || id == 45000) return true;
        return WidgetDefinition.ALL.get(id).map(definition -> {
            int action = definition.getActionType();
            return action == 1 || action == 4 || action == 5;
        }).orElse(false);
    }

    public boolean allowsWorldInteraction() {
        return main < 0 && !fullscreen;
    }

    public void setHidden(int id, boolean hiddenUntilHovered) {
        if (hiddenUntilHovered) hidden.add(id);
        else hidden.remove(id);
        components = null;
    }

    private void addTree(Set<Integer> active, int root) {
        if (root < 0) return;
        var pending = new ArrayDeque<Integer>();
        pending.add(root);
        while (!pending.isEmpty()) {
            int id = pending.removeFirst();
            if (hidden.contains(id) || !active.add(id)) continue;
            WidgetDefinition.ALL.get(id).ifPresent(def -> {
                if (def.getChildren() != null) pending.addAll(def.getChildren());
            });
        }
    }

    public boolean isDialogueComponent(int id) {
        return contains(dialogue, id);
    }

    /**
     * Returns whether {@code id} is a visible part of the interface {@code root}, open or not.
     */
    boolean contains(int root, int id) {
        if (root < 0) return false;
        var children = new HashSet<Integer>();
        addTree(children, root);
        return children.contains(id);
    }

    /**
     * Returns the main interface the server opened, or -1.
     */
    int getMain() {
        return main;
    }

    /**
     * Returns the interface on a side tab, or -1.
     */
    int getTab(TabIndex tab) {
        return tabs.getOrDefault(tab, -1);
    }

    /**
     * Returns whether an interface such as the bank's inventory covers the side tabs.
     */
    boolean coversTabs() {
        return side >= 0;
    }

    boolean isFullscreen() {
        return fullscreen;
    }

    public void setItems(int widget, Collection<Item> entries) {
        var slots = new HashMap<Integer, Integer>();
        int index = 0;
        for (Item item : entries) {
            if (item != null) slots.put(index, item.getId());
            index++;
        }
        items.put(widget, slots);
    }

    public void updateItems(int widget, Collection<IndexedItem> entries) {
        var slots = items.computeIfAbsent(widget, key -> new HashMap<>());
        for (IndexedItem item : entries) {
            if (item.getId() < 0) slots.remove(item.getIndex());
            else slots.put(item.getIndex(), item.getId());
        }
    }

    public void clearItems(int widget) {
        items.remove(widget);
    }

    public boolean matchesItem(int widget, int slot, int item) {
        var slots = items.get(widget);
        return slots != null && slots.getOrDefault(slot, -1) == item;
    }

    public Event beginEvent(Event event) {
        Event previous = currentEvent;
        currentEvent = event;
        return previous;
    }

    public void endEvent(Event previous) {
        currentEvent = previous;
    }

    /**
     * Captures the exact standard window and selection that caused the current input prompt.
     */
    public void openPrompt(Player player) {
        prompt = player.getOverlays().getOverlay(OverlayType.INPUT);
        promptWindow = player.getOverlays().getOverlay(OverlayType.WIDGET_STANDARD);
        promptItem = currentEvent instanceof WidgetItemClickEvent click ? click : null;
    }

    public boolean allowsPrompt(Player player) {
        return prompt != null && prompt == player.getOverlays().getOverlay(OverlayType.INPUT)
                && promptWindow == player.getOverlays().getOverlay(OverlayType.WIDGET_STANDARD)
                && (promptItem == null || ClientPacketValidator.allowsWidgetItem(player, promptItem, this));
    }

    /**
     * Reports repeated invalid input at most once per minute for this connection.
     * Occasional stale clicks are expected during ordinary interface transitions.
     */
    public int recordRejectedInput() {
        int count = ++rejectedInputs;
        long now = System.nanoTime();
        if (count < 25 || lastRejectionLog != 0 && now - lastRejectionLog < 60_000_000_000L) return 0;
        lastRejectionLog = now;
        rejectedInputs = 0;
        return count;
    }

    public void clearPrompt() {
        prompt = null;
        promptWindow = null;
        promptItem = null;
    }
}
