package io.luna.game.model.map;

import io.luna.LunaContext;
import io.luna.game.model.Position;
import io.luna.game.model.Region;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.SequencedSet;
import java.util.Set;

import static com.google.common.base.Preconditions.checkState;
import static org.apache.logging.log4j.util.Unbox.box;

/**
 * A pool that assigns {@link DynamicMapSpace} regions to instances of {@link DynamicMap}.
 *
 * <p>Pre-generates large sets of valid 128x128 areas in memory from world regions. Ensures isolation
 * between instances, and reclaims space when they're deleted.</p>
 *
 * <ul>
 *     <li>All active instances are tracked</li>
 *     <li>Spaces are allocated to avoid overlap with other instances</li>
 *     <li>Ensures the world always has space for more instancing</li>
 * </ul>
 *
 * @author lare96
 */
public class DynamicMapSpacePool {

    /**
     * The logger instance.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * Pooled space starts at this {@code x} coordinate, east of every real map square.
     */
    public static final int MIN_X = 6400;

    /**
     * The context.
     */
    private final LunaContext context;

    /**
     * The pool of empty map space, with the most recently released space first.
     */
    private final SequencedSet<DynamicMapSpace> emptySpacePool = new LinkedHashSet<>();

    /**
     * A set of active instances with assigned space.
     */
    private final Set<DynamicMap> instances = new LinkedHashSet<>();

    /**
     * Creates a new {@link DynamicMapSpacePool}.
     *
     * @param context The context.
     */
    public DynamicMapSpacePool(LunaContext context) {
        this.context = context;
    }

    /**
     * Builds the pool of {@link DynamicMapSpace} types. A huge portion of empty space is analyzed and
     * formatted into 128x128 areas in preparation to be assigned to a {@link DynamicMap}.
     * <p>
     * We do this on startup so we can request map space for instances instantly while the server is running.
     */
    public void buildEmptySpacePool() {
        if (emptySpacePool.isEmpty()) {

            // Loop through empty space.
            int lowerRegionBound = 25_000;
            int upperRegionBound = 42_800; // Increase this = Increase generated map spaces.
            int potentialSize = upperRegionBound - lowerRegionBound;
            Set<Region> emptyRegions = new LinkedHashSet<>(potentialSize);
            for (int regionId = lowerRegionBound; regionId < upperRegionBound; regionId++) {
                Region region = new Region(regionId);
                Position base = region.getAbsPosition();
                if (base.getX() >= MIN_X && base.getY() >= 100 && base.getY() <= 5248) { // Must be within valid instance coordinates.
                    emptyRegions.add(region);
                }
            }

            // Build dynamic map spaces from empty regions.
            Set<Region> usedRegions = new HashSet<>();
            for (Region primary : emptyRegions) {
                DynamicMapSpace emptySpace = new DynamicMapSpace(primary);
                if (emptySpace.getAllRegions().stream().anyMatch(region ->
                        context.getCache().getMapIndexTable().getIndexTable().containsKey(region))) continue;

                // Are all generated padding regions on empty space?
                if (!emptyRegions.containsAll(emptySpace.getAllPaddingRegions()) ||
                        // Have any regions in the space already been used?
                        usedRegions.contains(primary) ||
                        usedRegions.contains(emptySpace.getPaddingTop()) ||
                        usedRegions.contains(emptySpace.getPaddingRight()) ||
                        usedRegions.contains(emptySpace.getPaddingTopRight())) {
                    continue;
                }
                emptySpacePool.add(emptySpace); // Add the empty space.
                usedRegions.addAll(emptySpace.getAllRegions()); // Record that we've used these regions.
            }
            logger.debug("Created {} pooled dynamic map spaces.", box(emptySpacePool.size()));
        }
    }

    /**
     * Requests a {@link DynamicMapSpace} from the backing pool to be assigned to {@code map}.
     *
     * @param map The map to request space for.
     */
    public void request(DynamicMap map) {
        if (emptySpacePool.isEmpty() && instances.isEmpty()) buildEmptySpacePool();
        if (map.getAssignedSpace() == null) {
            DynamicMapSpace foundSpace = null;
            Iterator<DynamicMapSpace> it = emptySpacePool.iterator();
            while (it.hasNext()) {
                DynamicMapSpace nextSpace = it.next();
                boolean visible = false;
                for (DynamicMap usedMap : instances) {
                    if (usedMap.getAssignedSpace().isNear(nextSpace)) {
                        // An instance in use is visible to the proposed empty space. Skip it.
                        visible = true;
                        break;
                    }
                }
                if (visible) {
                    // Try again with another piece of empty space.
                    continue;
                }
                foundSpace = nextSpace;
                it.remove();
                break;
            }
            checkState(foundSpace != null,
                    "No empty space left in the pool! Ensure all instances are deleted when no longer in use.");
            if (instances.add(map)) {
                map.setAssignedSpace(foundSpace);
            }
        }
    }

    /**
     * Releases the {@link DynamicMapSpace} held by {@code map} and returns it to the pool.
     *
     * @param map The map to release space for.
     */
    void release(DynamicMap map) {
        if (map.getAssignedSpace() != null && instances.remove(map)) {
            // Reuse the released space and its chunk repositories before opening fresh space.
            DynamicMapSpace assignedSpace = map.getAssignedSpace();
            emptySpacePool.addFirst(assignedSpace);
            map.setAssignedSpace(null);
        }
    }

    /**
     * Maps a tile of any active instance back to the real tile it was copied from.
     *
     * @param position The position to look up.
     * @return The real tile, or {@code null} when no active instance maps {@code position}.
     */
    public Position getRealPosition(Position position) {
        if (position.getX() < MIN_X) return null;
        for (DynamicMap map : instances) {
            Position real = map.getRealPosition(position);
            if (real != null) return real;
        }
        return null;
    }

    /**
     * @return An immutable set of all active instances.
     */
    public Set<DynamicMap> getInstances() {
        return Collections.unmodifiableSet(instances);
    }
}
