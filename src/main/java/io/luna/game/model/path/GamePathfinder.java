package io.luna.game.model.path;

import io.luna.game.model.Locatable;
import io.luna.game.model.Position;
import io.luna.game.model.Region;
import io.luna.game.model.collision.CollisionManager;

import java.util.Deque;

/**
 * A generic pathfinding engine capable of computing a path between two {@link Locatable}s.
 * <p>
 * Concrete pathfinders define the search and its movement rules.
 * </p>
 *
 * @param <T> The locatable type used by this pathfinder (e.g., {@link Position} or {@link Region}).
 * @author lare96
 */
public abstract class GamePathfinder<T extends Locatable> {

    /**
     * The collision manager used for evaluating movement and adjacency rules.
     */
    protected final CollisionManager collisionManager;

    /**
     * Creates a new pathfinder instance.
     *
     * @param collisionManager The {@link CollisionManager} used for tile traversal checks,
     * obstacle detection, and movement validation.
     */
    public GamePathfinder(CollisionManager collisionManager) {
        this.collisionManager = collisionManager;
    }

    /**
     * Computes a valid path from the origin to the target locatable.
     * <p>
     * The returned {@link Deque} contains a sequence of intermediate steps. Implementations may return {@code null}
     * if no path exists.
     *
     * @param origin The starting locatable.
     * @param target The target locatable.
     * @return A deque representing the path to the target, or an empty deque if no route exists.
     */
    public abstract PathResult<T> find(T origin, T target);

    /**
     * Determines whether this pathfinder is able to search for a path between the two locatables. A pathfinder that
     * limits its ordinary search range returns {@code false} for destinations that require a journey.
     *
     * @param origin The starting locatable.
     * @param target The target locatable.
     * @return {@code true} if {@link #find(Locatable, Locatable)} can search for this path, otherwise {@code false}.
     */
    public boolean supports(T origin, T target) {
        return true;
    }

}
