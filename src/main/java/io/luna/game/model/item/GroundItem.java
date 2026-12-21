package io.luna.game.model.item;

import com.google.common.base.MoreObjects;
import io.luna.LunaContext;
import io.luna.game.model.EntityState;
import io.luna.game.model.EntityType;
import io.luna.game.model.Position;
import io.luna.game.model.StationaryEntity;
import io.luna.game.model.chunk.ChunkUpdatableMessage;
import io.luna.game.model.chunk.ChunkUpdatableRequest;
import io.luna.game.model.chunk.ChunkUpdatableView;
import io.luna.game.model.def.ItemDefinition;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.attr.AttributeMap;
import io.luna.game.model.mob.bot.Bot;
import io.luna.net.msg.out.AddGroundItemMessageWriter;
import io.luna.net.msg.out.RemoveGroundItemMessageWriter;
import io.luna.net.msg.out.UpdateGroundItemMessageWriter;

import java.util.Objects;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A {@link StationaryEntity} representing an item lying on a world tile (a "ground item").
 * <p>
 * Ground items are rendered through the chunk update system and are visible to players according to their
 * {@link ChunkUpdatableView}.
 * <p>
 * <b>Stack rules:</b> This class enforces that non-stackable item definitions may only exist as single units on the
 * ground (amount must be {@code 1}). Any "multiple" non-stackable drop must be represented as multiple
 * {@link GroundItem} entities (one per unit).
 * <p>
 * <b>Expiration:</b> Expiration is controlled by an internal tick counter:
 * <ul>
 *   <li>{@code expireTicks == -1} means the item does not expire</li>
 *   <li>{@code expireTicks >= 0} means the item is expiring and the value represents elapsed ticks</li>
 * </ul>
 * <p>
 * <b>Identity equality:</b> {@link #equals(Object)} and {@link #hashCode()} use identity semantics (this instance
 * only).
 *
 * @author lare96
 */
public class GroundItem extends StationaryEntity {

    /**
     * The item identifier.
     */
    private final int id;

    /**
     * The item amount. Always {@code 1} for non-stackable item definitions.
     */
    private int amount;

    /**
     * Expiration tick counter.
     * <p>
     * Value meanings:
     * <ul>
     *   <li>{@code -1} => not expiring</li>
     *   <li>{@code 0+} => expiring; counts elapsed ticks since expiration started</li>
     * </ul>
     */
    private int expireTicks;

    /**
     * Ticks added to the public lifetime when a merge refreshes despawn before the pile reveals.
     */
    private int publicLifetimeExtension;

    /**
     * The original visibility view, whose bots track this drop until it leaves the world, including after
     * public promotion. Retaining it allows removal to clear their tracking even when the current view is global.
     */
    private final ChunkUpdatableView originalView;

    /**
     * The player who fired this recovered projectile, or null for ordinary ground items.
     */
    private final Player rangedAmmoOwner;

    /**
     * If this ground item has been picked up.
     */
    private boolean pickedUp;

    /**
     * Creates a new {@link GroundItem}.
     *
     * @param context The active {@link LunaContext} instance.
     * @param id The item identifier.
     * @param amount The item amount.
     * @param position The world position of the item.
     * @param view The visibility rules for this item.
     */
    public GroundItem(LunaContext context, int id, int amount, Position position, ChunkUpdatableView view) {
        this(context, id, amount, position, view, null);
    }


    private GroundItem(LunaContext context, int id, int amount, Position position, ChunkUpdatableView view,
                       Player rangedAmmoOwner) {
        super(context, position, EntityType.ITEM, view);
        checkArgument(ItemDefinition.isIdValid(id), "Invalid item identifier.");
        checkArgument(amount > 0, "Amount must be above 0.");
        this.id = id;
        this.amount = amount;

        this.rangedAmmoOwner = rangedAmmoOwner;
        originalView = view;
    }

    /**
     * Creates a new {@link GroundItem}.
     * <p>
     * If {@code item} is a {@link DynamicItem}, its attributes are copied onto this ground item via
     * {@link #setAttributes(AttributeMap)}.
     *
     * @param context The active {@link LunaContext} instance.
     * @param item The item stack to place on the ground.
     * @param position The world position of the item.
     * @param view The visibility rules for this item.
     */
    public GroundItem(LunaContext context, Item item, Position position, ChunkUpdatableView view) {
        this(context, item.getId(), item.getAmount(), position, view);
        if (item.isDynamic()) {
            setAttributes(item.asDynamic().attributes());
        }
    }

    /**
     * Creates a recoverable projectile with normal local visibility and the shooter retained for pickup policy.
     */
    public static GroundItem firedAmmo(Player owner, Item item, Position position) {
        ChunkUpdatableView view = ChunkUpdatableView.localView(owner);
        GroundItem drop = new GroundItem(owner.getContext(), item.getId(), item.getAmount(), position, view,
                owner);
        if (item.isDynamic()) {
            drop.setAttributes(item.asDynamic().attributes());
        }
        return drop;
    }

    /**
     * Returns the original projectile owner even after the normal public reveal.
     */
    public Player getRangedAmmoOwner() {
        return rangedAmmoOwner;
    }

    /**
     * Uses identity-based hashing.
     * <p>
     * Ground items represent physical drop entities in the world. Even if two drops share the same id, amount,
     * position, and view, they are still separate entities.
     * <p>
     * For example, two {@code abyssal whip} drops on the same tile may have identical data, but they are distinct
     * world objects and must be treated independently.
     * <p>
     * Identity-based hashing ensures each drop remains uniquely tracked regardless of field equality.
     */
    @Override
    public final int hashCode() {
        return System.identityHashCode(this);
    }

    /**
     * Uses identity-based equality.
     *
     * @see #hashCode()
     */
    @Override
    public final boolean equals(Object obj) {
        return this == obj;
    }

    @Override
    public final String toString() {
        return MoreObjects.toStringHelper(this)
                .add("id", id)
                .add("amount", amount)
                .add("x", position.getX())
                .add("y", position.getY())
                .add("z", position.getZ())
                .add("view", getView())
                .toString();
    }

    /**
     * Ground items do not occupy collision size in the world model.
     *
     * @return Always {@code 0}.
     */
    @Override
    public final int size() {
        return 0;
    }

    /**
     * Ground items do not occupy collision size in the world model.
     *
     * @return Always {@code 0}.
     */
    @Override
    public final int sizeX() {
        return 0;
    }

    /**
     * Ground items do not occupy collision size in the world model.
     *
     * @return Always {@code 0}.
     */
    @Override
    public final int sizeY() {
        return 0;
    }

    @Override
    protected final ChunkUpdatableMessage showMessage(int offset) {
        return new AddGroundItemMessageWriter(id, amount, offset);
    }

    @Override
    protected final ChunkUpdatableMessage hideMessage(int offset) {
        return new RemoveGroundItemMessageWriter(id, offset);
    }

    @Override
    protected void onActive() {
        if (!getView().isGlobal()) {
            for (Player player : getView()) {
                if (player instanceof Bot) {
                    player.asBot().getViewableItems().add(this);
                }
            }
        }
    }

    @Override
    protected void onInactive() {
        if (!originalView.isGlobal()) {
            for (Player player : originalView) {
                if (player instanceof Bot) {
                    player.asBot().getViewableItems().remove(this);
                }
            }
        }
    }

    /**
     * Preserves visibility when a drop is split into separate items.
     *
     * @param amount The amount in the new ground item.
     * @return The ground item with the same visibility restriction.
     */
    GroundItem withAmount(int amount) {
        return new GroundItem(getContext(), id, amount, getPosition(), getView(), rangedAmmoOwner);
    }

    /**
     * Returns the recipient of an NPC death drop, even after the drop becomes public.
     *
     * @return The original sole recipient, or {@code null} if no player received the drop.
     */
    public final Player getNpcLootRecipient() {
        if (!(this instanceof DeathGroundItem deathDrop) || !(deathDrop.getOrigin() instanceof Npc)) {
            return null;
        }

        var viewers = originalView.iterator();
        Player recipient = viewers.hasNext() ? viewers.next() : null;
        return viewers.hasNext() ? null : recipient;
    }

    /**
     * Starts the public lifetime of this private drop while retaining its identity, subtype and attributes.
     * Death recovery and pending pickup references continue to identify the same active entity.
     */
    final void makePublic() {
        changeView(ChunkUpdatableView.globalView());
        expireTicks = 0;
    }

    /**
     * Checks content-specific eligibility immediately before a ground item is collected.
     */
    public boolean canBePickedUpBy(Player player) {
        return true;
    }

    /**
     * Invoked when this ground item is picked up.
     *
     * @param player The player that picked this item up.
     */
    public void onPickedUp(Player player) {
    }

    /**
     * Returns whether this queued drop can become visible when space opens on its tile.
     */
    public boolean canPromoteFromQueue() {
        return true;
    }

    /**
     * Invoked when this item is about to transition from {@code local (tradeable) -> global} or 
     * {@code local (untradeable) -> expired}.
     *
     * @return {@code true} to proceed with the transition, {@code false} to skip it for this tick.
     */
    public boolean onLocalExpiration() {
        return true;
    }

    /**
     * Invoked when this item is about to transition from global -> expired.
     *
     * @return {@code true} to proceed with the transition, {@code false} to skip it for this tick.
     */
    public boolean onGlobalExpiration() {
        return true;
    }

    /**
     * Returns the number of ticks this item can remain globally visible.
     */
    protected int globalLifetimeTicks() {
        return GroundItemList.GLOBAL_TICKS;
    }

    /**
     * Refreshes despawn while keeping the original reveal countdown for a private tradeable pile.
     */
    final void refreshMergedLifetime() {
        if (isLocal() && def().isTradeable()) {
            publicLifetimeExtension = expireTicks;
        } else {
            expireTicks = 0;
            publicLifetimeExtension = 0;
        }
    }

    /**
     * Returns the additional public lifetime earned by merging before reveal.
     */
    final int publicLifetimeExtension() {
        return publicLifetimeExtension;
    }

    /**
     * Enables or disables expiration for this ground item.
     * <p>
     * When enabling expiration:
     * <ul>
     *   <li>if expiration was previously disabled, tick counter becomes {@code 0}</li>
     * </ul>
     * <p>
     * When disabling expiration:
     * <ul>
     *   <li>tick counter becomes {@code -1}</li>
     * </ul>
     *
     * @param expire {@code true} to enable expiration, false to disable.
     */
    public final void setExpire(boolean expire) {
        if (expire && expireTicks == -1) {
            expireTicks = 0;
        } else if (!expire && expireTicks >= 0) {
            expireTicks = -1;
            publicLifetimeExtension = 0;
        }
    }

    /**
     * Increments the expiration tick counter by 1.
     *
     * @return The updated expiration tick count.
     */
    public final int addExpireTick() {
        int newValue = getExpireTicks() + 1;
        setExpireTicks(newValue);
        return newValue;
    }

    /**
     * Sets the current expiration tick counter.
     *
     * @param ticks The new tick counter value.
     */
    public final void setExpireTicks(int ticks) {
        expireTicks = ticks;
    }

    /**
     * @return The current expiration tick counter value ({@code -1} if not expiring).
     */
    public final int getExpireTicks() {
        return expireTicks;
    }

    /**
     * Returns ticks until this drop becomes public or is removed, or -1 for persistent drops.
     */
    public final int getRemainingLifetimeTicks() {
        if (!isExpiring()) return -1;
        int lifetime = GroundItemList.expirationTransitionTicks(this);
        return Math.max(0, lifetime - expireTicks);
    }

    /**
     * @return {@code true} if this item is configured to expire.
     */
    public final boolean isExpiring() {
        return expireTicks >= 0;
    }

    /**
     * Retrieves the {@link ItemDefinition} for this ground item's {@link #id}.
     *
     * @return The item definition for this ground item.
     */
    public final ItemDefinition def() {
        return ItemDefinition.ALL.retrieve(id);
    }

    /**
     * @return The item identifier.
     */
    public final int getId() {
        return id;
    }

    /**
     * Updates the visible amount of this ground item in-place.
     * <p>
     * This sends an {@link UpdateGroundItemMessageWriter} to relevant viewers via the chunk update system, then
     * updates {@link #amount} server-side.
     * <p>
     * Constraints:
     * <ul>
     *   <li>{@code value > 0}</li>
     *   <li>if the item definition is non-stackable, the amount must remain {@code 1}</li>
     * </ul>
     *
     * @param value The new amount.
     * @throws IllegalArgumentException if {@code value <= 0} or violates non-stackable constraints.
     */
    public final void updateAmount(int value) {
        checkArgument(value > 0, "amount cannot be < 0");
        checkArgument(def().isStackable() || value == 1,
                "Non-stackable ground items have a maximum amount of 1.");

        int offset = getChunk().offset(position);
        UpdateGroundItemMessageWriter msg = new UpdateGroundItemMessageWriter(offset, id, amount, value);
        chunkRepository.queueUpdate(new ChunkUpdatableRequest(this, msg, false));
        amount = value;
    }

    /**
     * @return The current item amount.
     */
    public final int getAmount() {
        return amount;
    }

    /**
     * Converts this ground item back into an {@link Item}.
     * <p>
     * If this ground item has attributes (dynamic data), a {@link DynamicItem} is created using the stored attributes.
     * Otherwise, a normal {@link Item} is created using this ground item's id and amount.
     *
     * @return A new item instance representing this ground item.
     */
    public final Item toItem() {
        return hasAttributes() ? new DynamicItem(id, attributes()) : new Item(id, amount);
    }

    /**
     * Marks this ground item as picked up by {@code player}.
     *
     * @param player The player that picked up this ground item.
     */
    public void setPickedUp(Player player) {
        if (state == EntityState.INACTIVE && !pickedUp) {
            pickedUp = true;
            onPickedUp(player);
        }
    }

    /**
     * @return {@code true} if this ground item has been picked up by a player.
     */
    public boolean isPickedUp() {
        return pickedUp;
    }
}
