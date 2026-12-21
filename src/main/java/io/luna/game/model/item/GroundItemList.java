package io.luna.game.model.item;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Iterators;
import com.google.common.collect.ListMultimap;
import io.luna.game.model.EntityState;
import io.luna.game.model.EntityType;
import io.luna.game.model.Position;
import io.luna.game.model.StationaryEntityList;
import io.luna.game.model.World;
import io.luna.game.model.chunk.ChunkUpdatableView;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.task.Task;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.Spliterators;

import static com.google.common.base.Preconditions.checkState;

/**
 * A {@link StationaryEntityList} implementation that owns and manages every {@link GroundItem} in a {@link World}.
 * <p>
 * <b>Primary responsibilities:</b>
 * <ul>
 *     <li><b>Tile-indexed storage</b> via a {@link ListMultimap} keyed by {@link Position} for fast per-tile lookups.</li>
 *     <li><b>Visibility lifecycle</b> by calling {@link GroundItem#show()} on registration and {@link GroundItem#hide()}
 *     on removal, using the item's {@link ChunkUpdatableView} for local/global visibility rules.</li>
 *     <li><b>Stack merging</b> for compatible temporary items on the same tile with the same viewers.</li>
 *     <li><b>Expiration processing</b> driven by a tick task that converts local tradeable items to global after a delay,
 *     and removes items after their lifetime expires.</li>
 * </ul>
 * <p>
 * <b>Tile cap / client limitation:</b>
 * RuneScape clients have an upper bound on the number of ground-item models per tile. This list enforces a hard cap of
 * {@value #MAX_ITEMS_PER_TILE} items per {@link Position}. When a tile is full, additional items are queued in
 * {@link #pending} until space becomes available.
 *
 * @author lare96
 */
public final class GroundItemList extends StationaryEntityList<GroundItem> {

    /**
     * The number of ticks before a tradeable local item becomes global.
     */
    public static final int TRADEABLE_LOCAL_TICKS = 100;

    /**
     * The number of ticks before an untradeable local item is removed.
     */
    public static final int UNTRADEABLE_LOCAL_TICKS = 300;

    /**
     * The number of ticks before a global item is removed.
     */
    public static final int GLOBAL_TICKS = 300;

    /**
     * The maximum number of ground items that may be visible on a single tile.
     * <p>
     * The client builds a right-click entry for every action of every item on a hovered tile into a fixed
     * 500-entry menu array, with no bounds check. At up to three entries per item (two ground actions and
     * "Examine"), 128 items stays within the client's own 400-entry soft limit and leaves room for other entries.
     */
    private static final int MAX_ITEMS_PER_TILE = 128;

    /**
     * Shares expiration policy with developer inspection without duplicating lifetime constants.
     */
    static int expirationTransitionTicks(GroundItem item) {
        return item.isGlobal() ? item.globalLifetimeTicks() + item.publicLifetimeExtension() :
                item.def().isTradeable() ? TRADEABLE_LOCAL_TICKS : UNTRADEABLE_LOCAL_TICKS;
    }

    /**
     * A {@link Task} that processes ground item expiration.
     */
    private final class ExpirationTask extends Task {

        /**
         * Creates a new {@link ExpirationTask} that runs once per tick.
         */
        public ExpirationTask() {
            super(false, 1);
        }

        @Override
        protected void execute() {
            processPendingItems();
            processItems();
        }

        /**
         * Scans active items and updates their expiration state.
         */
        private void processItems() {
            Iterator<GroundItem> it = active.values().iterator();
            while (it.hasNext()) {
                GroundItem item = it.next();
                if (!item.isExpiring()) {
                    continue;
                }

                boolean isTradeable = item.def().isTradeable();
                int expireTicks = item.addExpireTick();

                if (item.isLocal()) {
                    if (isTradeable && expireTicks >= TRADEABLE_LOCAL_TICKS) {
                        /*
                         * Local + tradeable: publish the same drop, preserving recovery references and item state.
                         */
                        if (item.onLocalExpiration()) {
                            item.makePublic();
                        }
                    } else if (!isTradeable && expireTicks >= UNTRADEABLE_LOCAL_TICKS) {
                        /*
                         * Local + untradeable: remove after local-only lifetime.
                         */
                        if (item.onLocalExpiration()) {
                            it.remove();
                            item.hide();
                            item.setState(EntityState.INACTIVE);
                        }
                    }
                } else if (item.isGlobal() && expireTicks >= expirationTransitionTicks(item)) {
                    /*
                     * Global: remove after global lifetime.
                     */
                    if (item.onGlobalExpiration()) {
                        it.remove();
                        item.hide();
                        item.setState(EntityState.INACTIVE);
                    }
                }
            }
        }

        /**
         * Drains queued items from {@link #pending} into {@link #active} when a tile has available capacity.
         * <p>
         * Eligible items are promoted per-tile, in insertion order, until the tile reaches {@link #MAX_ITEMS_PER_TILE}.
         */
        private void processPendingItems() {
            List<Position> positionList = new ArrayList<>(pending.keys());
            for (Position position : positionList) {
                List<GroundItem> activeList = active.get(position);
                int spaces = MAX_ITEMS_PER_TILE - activeList.size();
                if (spaces < 1) {
                    /*
                     * No spaces yet; leave these queued.
                     */
                    continue;
                }

                Iterator<GroundItem> it = pending.get(position).iterator();
                while (it.hasNext()) {
                    GroundItem pendingItem = it.next();
                    if (!pendingItem.canPromoteFromQueue()) {
                        continue;
                    }
                    if (pendingItem.def().isStackable() && tryMerge(pendingItem)) {
                        it.remove();
                        continue;
                    }
                    pendingItem.setState(EntityState.ACTIVE);
                    pendingItem.show();
                    activeList.add(pendingItem);
                    it.remove();

                    if (--spaces <= 0) {
                        /*
                         * Tile is full again; keep the rest queued.
                         */
                        break;
                    }
                }
            }
        }
    }

    /**
     * Active ground items, keyed by exact tile {@link Position}.
     */
    private final ListMultimap<Position, GroundItem> active = ArrayListMultimap.create(128, 12);

    /**
     * Overflow queue for tiles that have reached {@link #MAX_ITEMS_PER_TILE}.
     * <p>
     * Items in this multimap are <b>not visible</b> until promoted by {@link ExpirationTask#processPendingItems()}.
     */
    private final ListMultimap<Position, GroundItem> pending = ArrayListMultimap.create(128, 12);

    /**
     * If the expiration task has been scheduled.
     */
    private boolean expiring;

    /**
     * Creates a new {@link GroundItemList}.
     *
     * @param world The owning world instance.
     */
    public GroundItemList(World world) {
        super(world, EntityType.ITEM);
    }

    @Override
    public Spliterator<GroundItem> spliterator() {
        return Spliterators.spliterator(active.values(), Spliterator.NONNULL | Spliterator.SIZED | Spliterator.ORDERED);
    }

    @Override
    public Iterator<GroundItem> iterator() {
        return Iterators.unmodifiableIterator(active.values().iterator());
    }

    @Override
    protected boolean onRegister(GroundItem item) {
        return (item.def().isStackable() && tryMerge(item)) || add(item);
    }

    @Override
    protected boolean onUnregister(GroundItem item) {
        /*
         * Remove this exact entity, never another one on the tile with the same id and view.
         */
        return removeFromSet(item);
    }

    /**
     * Removes a collected drop and runs its pickup hook. The caller checks whether the player can receive the item.
     *
     * @param item The drop being collected.
     * @param player The player collecting the drop.
     * @return {@code true} if this drop was collected.
     */
    public boolean pickUp(GroundItem item, Player player) {
        if (!item.isVisibleTo(player) || !item.canBePickedUpBy(player) || !unregister(item)) {
            return false;
        }
        item.setPickedUp(player);
        return true;
    }

    /**
     * Expires this exact drop, including an overflow drop waiting to become visible.
     * Pending drops are still {@link EntityState#NEW}, so ordinary unregistration cannot remove them.
     *
     * @param item The drop whose content-specific lifetime has ended.
     * @return {@code true} if the drop was removed from this list.
     */
    public boolean expire(GroundItem item) {
        return removeFromSet(item);
    }

    @Override
    public int size() {
        return active.size();
    }

    /**
     * Starts the ground-item expiration task.
     * <p>
     * This should typically be called once during world initialization.
     *
     * @throws IllegalStateException If the expiration task has already been started.
     */
    public void startExpirationTask() {
        checkState(!expiring, "The expiration task has already been started.");
        expiring = true;
        world.schedule(new ExpirationTask());
    }

    /**
     * Merges into a compatible active pile on the same tile and updates its quantity in place.
     *
     * @param item The incoming pile.
     * @return Whether the incoming quantity was absorbed.
     */
    private boolean tryMerge(GroundItem item) {
        if (!item.isExpiring() || item.hasAttributes() || !isOrdinaryDrop(item)) {
            return false;
        }

        Player recipient = item.getNpcLootRecipient();
        for (GroundItem existing : active.get(item.getPosition())) {
            if (existing.getId() != item.getId() || existing.isHidden() || !existing.isExpiring()
                    || existing.hasAttributes() || !existing.getView().equals(item.getView())
                    || existing.getNpcLootRecipient() != recipient
                    || existing.getRangedAmmoOwner() != item.getRangedAmmoOwner()
                    || !isOrdinaryDrop(existing)) {
                continue;
            }

            long amount = (long) existing.getAmount() + item.getAmount();
            if (amount > Integer.MAX_VALUE) {
                return false;
            }
            existing.updateAmount((int) amount);
            existing.refreshMergedLifetime();
            item.setState(EntityState.INACTIVE);
            return true;
        }
        return false;
    }

    /**
     * Keeps drops with custom lifecycle hooks or independent recovery references in separate piles.
     */
    private boolean isOrdinaryDrop(GroundItem item) {
        return item.getClass() == GroundItem.class ||
                (item instanceof DeathGroundItem deathDrop && deathDrop.getOrigin() instanceof Npc);
    }

    /**
     * Adds a ground item without stack merging.
     * <p>
     * For non-stackable definitions, {@link GroundItem#getAmount()} represents how many separate ground-item entities
     * should be created (1 per unit). For stackable definitions, only a single entity is created.
     *
     * @param item The item to add.
     * @return {@code true} if at least one entity was added.
     */
    private boolean add(GroundItem item) {
        int addAmount = item.def().isStackable() ? 1 : item.getAmount();
        if (addAmount == 1) {
            addToSet(item);
            return true;
        }

        boolean failed = true;
        for (int i = 0; i < addAmount; i++) {
            addToSet(item.withAmount(1));
            failed = false;
        }
        return !failed;
    }

    /**
     * Adds {@code item} to the backing multimap and shows it, if the tile has capacity.
     * <p>
     * If the tile is full, the item is queued into {@link #pending} instead, and will become visible later when
     * {@link ExpirationTask#processPendingItems()} promotes it.
     *
     * @param item The item to add.
     */
    private void addToSet(GroundItem item) {
        List<GroundItem> tileItems = active.get(item.getPosition());
        if (tileItems.size() < MAX_ITEMS_PER_TILE) {
            tileItems.add(item);
            item.setState(EntityState.ACTIVE);
            item.show();
        } else {
            /*
             * Tile overflow: keep it queued and invisible for now.
             */
            pending.put(item.getPosition(), item);
        }
    }

    /**
     * Removes {@code item} from either the active set or the pending queue, and hides it.
     * <p>
     * If the item is not present in either multimap, this returns {@code false}.
     *
     * @param item The item to remove.
     * @return {@code true} if the item was found and removed.
     */
    private boolean removeFromSet(GroundItem item) {
        if (active.remove(item.getPosition(), item) ||
                pending.remove(item.getPosition(), item)) {
            if (item.getState() == EntityState.ACTIVE) {
                item.hide();
            }
            item.setState(EntityState.INACTIVE);
            return true;
        }
        return false;
    }
}
