package io.luna.game.model.chunk;

import com.google.common.collect.ImmutableMap;
import io.luna.game.model.Direction;
import io.luna.game.model.Entity;
import io.luna.game.model.EntityState;
import io.luna.game.model.EntityType;
import io.luna.game.model.LocalEntity;
import io.luna.game.model.Position;
import io.luna.game.model.StationaryEntity;
import io.luna.game.model.World;
import io.luna.game.model.collision.CollisionMatrix;
import io.luna.game.model.item.GroundItem;
import io.luna.game.model.mob.Player;
import io.luna.game.model.object.GameObject;
import io.luna.net.msg.out.AddGroundItemMessageWriter;
import io.luna.net.msg.out.RemoveGroundItemMessageWriter;
import io.luna.net.msg.out.UpdateGroundItemMessageWriter;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;
import static io.luna.game.model.chunk.Chunk.SIZE;

/**
 * Per-chunk storage for {@link Entity} instances and queued chunk update requests.
 * <p>
 * Each {@link Chunk} owns a {@link ChunkRepository}. This repository is used by {@link ChunkManager} to:
 * <ul>
 *     <li>track which entities currently occupy the chunk (grouped by {@link EntityType})</li>
 *     <li>store and service queued {@link ChunkUpdatableRequest}s (temporary and persistent)</li>
 *     <li>maintain a {@link CollisionMatrix} for pathing/traversal checks on each height level</li>
 * </ul>
 * <p>
 * <b>Updates:</b>
 * <ul>
 *     <li>{@link #temporaryUpdates} stores one-tick requests (sounds, graphics, item amount changes, object
 *     animations, etc).</li>
 *     <li>{@link #persistentUpdates} caches requests that must survive across ticks and/or chunk clears
 *         (most commonly "show object/item" style updates).</li>
 * </ul>
 * <p>
 * <b>Collision snapshot:</b>
 * The repository maintains both live matrices ({@link #matrices}) and a volatile snapshot ({@link #snapshot}).
 * Callers may choose the snapshot for safe reads in contexts where the live matrices could be concurrently modified.
 *
 * @author lare96
 */
public final class ChunkRepository implements Iterable<Entity> {

    /**
     * The owning world instance.
     */
    private final World world;

    /**
     * The chunk this repository belongs to.
     */
    private final Chunk chunk;

    /**
     * The entities currently inside this chunk, grouped by {@link EntityType}.
     */
    private final ImmutableMap<EntityType, Set<Entity>> entities;

    /**
     * Cached persistent update requests for {@link StationaryEntity} types in this chunk.
     * <p>
     * This typically stores "display/show" style requests that must be re-applied when a player loads the chunk
     * or when the chunk is refreshed.
     */
    private final Map<StationaryEntity, ChunkUpdatableRequest> persistentUpdates = new LinkedHashMap<>();

    /**
     * One-tick update requests for {@link StationaryEntity} types in this chunk.
     * <p>
     * Examples: local graphics/sounds, temporary object animations, transient item changes, etc.
     */
    private final List<ChunkUpdatableRequest> temporaryUpdates = new ArrayList<>();

    /**
     * The set of removed static objects that need always-persisted requests.
     */
    private final Set<GameObject> removedStaticObjects = new HashSet<>();

    /**
     * The live collision matrices, initially blocked for missing cache data until an instance plane is installed.
     */
    private final CollisionMatrix[] matrices;

    /**
     * Volatile snapshot of {@link #matrices} for safe reads.
     * <p>
     * Updated by {@link #snapshotCollisionMap()}.
     */
    private volatile CollisionMatrix[] snapshot;

    /**
     * True if this chunk has no map data in the cache index table and should be treated as entirely untraversable.
     */
    private final boolean untraversable;

    /**
     * Destination planes installed by a private map despite this chunk having no native cache data.
     */
    private final boolean[] instancePlanes = new boolean[4];

    /**
     * Creates a new {@link ChunkRepository}.
     *
     * @param world The world instance.
     * @param chunk The chunk this repository is holding entities for.
     */
    ChunkRepository(World world, Chunk chunk) {
        this.world = world;
        this.chunk = chunk;

        EnumMap<EntityType, Set<Entity>> map = new EnumMap<>(EntityType.class);
        for (EntityType type : EntityType.ALL) {
            map.put(type, new HashSet<>());
        }
        entities = ImmutableMap.copyOf(map);

        untraversable = !world.getContext()
                .getCache()
                .getMapIndexTable()
                .getIndexTable()
                .containsKey(chunk.getAbsPosition().getRegion());

        // Chunks with no map data have every collision flag set, so queries against them always read as blocked.
        matrices = CollisionMatrix.createMatrices(Position.HEIGHT_LEVELS.upperEndpoint(), SIZE, SIZE, untraversable);
        snapshot = CollisionMatrix.createMatrices(Position.HEIGHT_LEVELS.upperEndpoint(), SIZE, SIZE, untraversable);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj instanceof ChunkRepository other) {
            return chunk.equals(other.chunk);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return chunk.hashCode();
    }

    /**
     * Iterates over every entity in this chunk across all {@link EntityType}s.
     *
     * @return An iterator over all entities in this chunk.
     */
    @Override
    public @NonNull Iterator<Entity> iterator() {
        return entities.values().stream().flatMap(Collection::stream).iterator();
    }

    /**
     * Determines whether {@code next} is traversable for an entity of {@code type} moving in {@code direction}.
     * <p>
     * This checks the {@link CollisionMatrix} for the appropriate height level and tile within this chunk.
     * <p>
     * Chunks without native cache data remain blocked except on planes installed by a private map.
     *
     * @param next The candidate tile position (absolute coordinates).
     * @param type The moving entity type.
     * @param direction The movement direction.
     * @param safe If {@code true}, read from the snapshot matrix; otherwise, read from the live matrix.
     * @return {@code true} if the tile is traversable.
     */
    public boolean traversable(Position next, EntityType type, Direction direction, boolean safe) {
        if (untraversable && !instancePlanes[next.getZ()]) {
            return false;
        }

        CollisionMatrix matrix = safe ? snapshot[next.getZ()] : matrices[next.getZ()];
        int x = next.getX(), y = next.getY();

        return !matrix.untraversable(x % SIZE, y % SIZE, type, direction);
    }

    /**
     * Creates and publishes a deep snapshot of the live collision matrices.
     * <p>
     * The snapshot is stored in {@link #snapshot} and can be used for thread safe read-only access via
     * {@link #traversable(Position, EntityType, Direction, boolean)} with {@code safe=true}.
     */
    public void snapshotCollisionMap() {
        CollisionMatrix[] copy = new CollisionMatrix[matrices.length];
        for (int i = 0; i < matrices.length; i++) {
            copy[i] = matrices[i].copy();
        }
        snapshot = copy;
    }

    /**
     * Adds an entity to this chunk.
     * <p>
     * The entity is placed into the set for its {@link EntityType}.
     *
     * @param entity The entity to add.
     * @throws IllegalStateException If the entity was already present in the set.
     */
    public void add(Entity entity) {
        Set<Entity> entitySet = entities.get(entity.getType());
        if (entitySet != null && entitySet.add(entity) && entity.getType() == EntityType.PLAYER && entitySet.size() == 1) {
            world.getChunks().updatePlayerCoverage(chunk, 1);
        }
    }

    /**
     * Removes an entity from this chunk.
     * <p>
     * The entity is removed from the set for its {@link EntityType}.
     *
     * @param entity The entity to remove.
     * @throws IllegalStateException If the entity was not present in the set.
     */
    public void remove(Entity entity) {
        Set<Entity> entitySet = entities.get(entity.getType());
        if (entitySet != null && entitySet.remove(entity) && entity.getType() == EntityType.PLAYER && entitySet.isEmpty()) {
            world.getChunks().updatePlayerCoverage(chunk, -1);
        }
    }

    /**
     * Queues a temporary update request for this chunk.
     * <p>
     * The request is appended to {@link #temporaryUpdates} and will be considered by {@link #getUpdates(Player)}.
     * Persistent requests are still queued here first and later moved to {@link #persistentUpdates} by
     * {@link #resetUpdates()}, which runs at the end of this tick even if no player receives the request.
     *
     * @param update The update request to queue.
     */
    public void queueUpdate(ChunkUpdatableRequest update) {
        temporaryUpdates.add(update);
        world.getChunks().markUpdated(this);
    }

    /**
     * Removes a cached persistent update if present. Ground item removals are applied at the end of the tick.
     *
     * @param entity The stationary entity whose persistent request should be removed.
     */
    public void removeUpdate(StationaryEntity entity) {
        // Ground item synchronization needs the previous display until all viewers receive this tick's updates.
        if (!(entity instanceof GroundItem)) {
            persistentUpdates.remove(entity);
        }
    }

    /**
     * Clears all temporary updates and caches any persistent updates.
     * <p>
     * This method processes {@link #temporaryUpdates} and for each request:
     * <ul>
     *     <li>If the request is persistent and the target entity is active, it is cached in {@link #persistentUpdates}.</li>
     *     <li>If the request targets a {@link LocalEntity}, that entity's lifecycle is ended by setting it inactive.</li>
     *     <li>The request is removed from {@link #temporaryUpdates}.</li>
     * </ul>
     * <p>
     * Discard rule: persistent requests targeting inactive entities are not cached.
     */
    public void resetUpdates() {
        var it = temporaryUpdates.iterator();
        while (it.hasNext()) {
            var request = it.next();

            if (request.getUpdatable() instanceof GroundItem item) {
                if (request.getMessage() instanceof RemoveGroundItemMessageWriter) {
                    persistentUpdates.remove(item);
                } else if (request.getMessage() instanceof UpdateGroundItemMessageWriter quantity) {
                    persistentUpdates.computeIfPresent(item, (key, cached) ->
                            new ChunkUpdatableRequest(key, quantity.displayMessage(), true));
                }
            }

            if (request.isPersistent()) {
                StationaryEntity entity = (StationaryEntity) request.getUpdatable();

                // Discard requests with inactive entities instead of caching (exception for static objects).
                boolean removedStaticObject = entity instanceof GameObject && removedStaticObjects.contains(entity);
                if (entity.getState() == EntityState.INACTIVE && !removedStaticObject) {
                    it.remove();
                    continue;
                }

                /*
                 * Some requests must be persisted because the temporary list is cleared every tick.
                 * For example, an update request that displays or removes an object must be resent whenever
                 * a chunk is cleared of entities and rebuilt for a player.
                 */
                persistentUpdates.put(entity, request);
            }

            if (request.getUpdatable() instanceof LocalEntity entity) {
                // End life-cycle for local entities after their update has been processed.
                entity.setState(EntityState.INACTIVE);
            }

            it.remove();
        }
    }

    /**
     * Collects all queued temporary update messages that are visible to {@code player}.
     * <p>
     * Visibility is determined by {@link #isViewableFor(ChunkUpdatableRequest, Player)}.
     * <p>
     * Cached ground item displays provide the starting state when legacy updates need to rebuild a pile group.
     *
     * @param player The player to collect updates for.
     * @return A list of visible update messages.
     */
    public List<ChunkUpdatableMessage> getUpdates(Player player) {
        List<ChunkUpdatableRequest> visible = new ArrayList<>();
        Set<GroundPile> changedPiles = new LinkedHashSet<>();
        for (ChunkUpdatableRequest request : temporaryUpdates) {
            if (isViewableFor(request, player)) {
                visible.add(request);
                if (request.getUpdatable() instanceof GroundItem item
                        && (request.getMessage() instanceof RemoveGroundItemMessageWriter
                        || request.getMessage() instanceof UpdateGroundItemMessageWriter)) {
                    changedPiles.add(new GroundPile(item));
                }
            }
        }
        if (changedPiles.isEmpty()) {
            return visible.stream().map(ChunkUpdatableRequest::getMessage).toList();
        }

        List<ChunkUpdatableMessage> messages = new ArrayList<>();
        for (ChunkUpdatableRequest request : visible) {
            if (!(request.getUpdatable() instanceof GroundItem item) || !changedPiles.contains(new GroundPile(item))) {
                messages.add(request.getMessage());
            }
        }
        for (GroundPile pile : changedPiles) {
            appendGroundUpdates(player, pile, visible, messages);
        }
        return messages;
    }

    /**
     * Rebuilds a pile group when a legacy packet could select a different copy of the same item on the tile.
     */
    private void appendGroundUpdates(Player player, GroundPile pile, List<ChunkUpdatableRequest> visible,
                                     List<ChunkUpdatableMessage> messages) {
        Map<GroundItem, AddGroundItemMessageWriter> displayed = new LinkedHashMap<>();
        persistentUpdates.forEach((entity, request) -> {
            if (entity instanceof GroundItem item && pile.matches(item) && isViewableFor(request, player)
                    && request.getMessage() instanceof AddGroundItemMessageWriter display) {
                displayed.put(item, display);
            }
        });
        int previousCount = displayed.size();
        boolean overlaps = previousCount > 1;
        List<ChunkUpdatableMessage> changes = new ArrayList<>();
        for (ChunkUpdatableRequest request : visible) {
            if (!(request.getUpdatable() instanceof GroundItem item) || !pile.matches(item)) {
                continue;
            }

            ChunkUpdatableMessage message = request.getMessage();
            changes.add(message);
            if (message instanceof AddGroundItemMessageWriter display) {
                displayed.put(item, display);
                overlaps |= displayed.size() > 1;
            } else if (message instanceof RemoveGroundItemMessageWriter) {
                displayed.remove(item);
            } else if (message instanceof UpdateGroundItemMessageWriter quantity) {
                displayed.computeIfPresent(item, (key, oldDisplay) -> quantity.displayMessage());
            }
        }

        if (overlaps) {
            int offset = chunk.offset(pile.position());
            for (int i = 0; i < previousCount; i++) {
                messages.add(new RemoveGroundItemMessageWriter(pile.id(), offset));
            }
            messages.addAll(displayed.values());
        } else {
            messages.addAll(changes);
        }
    }

    /**
     * Identifies client ground items that share the same tile and item ID.
     *
     * @author lare96
     */
    private record GroundPile(Position position, int id) {

        private GroundPile(GroundItem item) {
            this(item.getPosition(), item.getId());
        }

        private boolean matches(GroundItem item) {
            return id == item.getId() && position.equals(item.getPosition());
        }
    }

    /**
     * Determines if {@code request} should be sent to {@code player}.
     * <p>
     * The updatable must appear on the player's height level, because the #377 client applies chunk updates to the
     * level it is on. Objects on bridge tiles appear one level below their map position. The request's
     * {@link ChunkUpdatableRequest#getView()} must also include the player.
     *
     * @param request The update request.
     * @param player The player.
     * @return {@code true} if {@code player} should receive the update.
     */
    static boolean isViewableFor(ChunkUpdatableRequest request, Player player) {
        ChunkUpdatable updatable = request.getUpdatable();
        if (updatable instanceof Entity entity) {
            int height = entity.getPosition().getZ();
            if (entity instanceof GameObject object && height > 0 &&
                    player.getWorld().getCollisionManager().isLoweredOnto(object, height - 1)) {
                height--;
            }
            if (height != player.getPosition().getZ()) {
                return false;
            }
        }
        return request.getView().isViewableFor(player);
    }

    /**
     * Returns the set of entities of a given {@link EntityType} in this chunk.
     * <p>
     * The returned set is the live backing set. Use {@link #add(Entity)} and {@link #remove(Entity)} for membership
     * changes so player search coverage stays synchronized.
     * <p>
     * This method performs an unchecked cast. The caller must ensure {@code E} matches the expected runtime
     * type for the provided {@code type}, otherwise a {@link ClassCastException} may occur later.
     *
     * @param type The entity type.
     * @param <E> The entity subtype expected by the caller.
     * @return The set of entities for {@code type}.
     */
    @SuppressWarnings("unchecked")
    public <E extends Entity> Set<E> getAll(EntityType type) {
        return (Set<E>) entities.get(type);
    }

    /**
     * Returns a stream over entities of the given type in this chunk.
     *
     * @param type The entity type.
     * @param <E> The entity subtype expected by the caller.
     * @return A stream of entities for {@code type}.
     */
    @SuppressWarnings("unchecked")
    public <E extends Entity> Stream<E> stream(EntityType type) {
        return (Stream<E>) getAll(type).stream();
    }

    /**
     * @return The world instance.
     */
    public World getWorld() {
        return world;
    }

    /**
     * @return The chunk this repository belongs to.
     */
    public Chunk getChunk() {
        return chunk;
    }

    /**
     * @return The backing entity map by type.
     * @see #add(Entity)
     * @see #remove(Entity)
     */
    public Map<EntityType, Set<Entity>> getAll() {
        return entities;
    }

    /**
     * @return The live collision matrices for this chunk.
     */
    public CollisionMatrix[] getMatrices() {
        return matrices;
    }

    /**
     * @return The current collision snapshot matrices.
     */
    public CollisionMatrix[] getSnapshot() {
        return snapshot;
    }

    /**
     * @return {@code true} if this chunk has no map data in the cache and is entirely blocked.
     */
    public boolean isUntraversable() {
        return untraversable;
    }

    /**
     * Returns an unmodifiable view of all cached persistent update requests.
     * <p>
     * These are typically re-applied by the chunk system when rebuilding a player's view of the chunk.
     *
     * @return An unmodifiable collection of persistent requests.
     */
    public Collection<ChunkUpdatableRequest> getPersistentUpdates() {
        return Collections.unmodifiableCollection(persistentUpdates.values());
    }

    /**
     * @return The set of removed static objects that need always-persisted requests.
     */
    public Set<GameObject> getRemovedStaticObjects() {
        return removedStaticObjects;
    }
    /**
     * Opens a previously empty destination plane before native terrain and object collision are installed.
     *
     * @param plane The destination plane.
     */
    public void prepareInstancePlane(int plane) {
        checkState(untraversable, "Instance space must have no native map.");
        matrices[plane].replace(CollisionMatrix.createMatrices(1, SIZE, SIZE)[0]);
        instancePlanes[plane] = true;
    }

    /**
     * Restores a released private-map chunk to blocked empty space after all entities have been removed.
     * Persistent object hides and queued updates must not leak into the next instance using this chunk.
     */
    public void clearInstance() {
        checkState(untraversable, "Cannot clear native map chunks.");
        checkState(entities.values().stream().allMatch(Set::isEmpty),
                "Remove instance entities before releasing a chunk.");
        CollisionMatrix[] blocked = CollisionMatrix.createMatrices(4, SIZE, SIZE, true);
        for (int plane = 0; plane < 4; plane++) {
            matrices[plane].replace(blocked[plane]);
            instancePlanes[plane] = false;
        }
        persistentUpdates.clear();
        temporaryUpdates.clear();
        removedStaticObjects.clear();
        snapshotCollisionMap();
    }

}
