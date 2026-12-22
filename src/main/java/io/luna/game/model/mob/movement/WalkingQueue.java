package io.luna.game.model.mob.movement;

import io.luna.game.model.Direction;
import io.luna.game.model.EntityType;
import io.luna.game.model.Position;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.path.route.RouteStrategy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A model representing a walking queue for a {@link Mob}.
 * <p>
 * Ordinary paths are checked against live collision before each walking and running step, using the mob's size and
 * {@link RouteStrategy}. A blocked step drops the remaining path. Higher-level systems such as {@link WalkingNavigator}
 * remain responsible for finding routes around obstacles. Scripted crossings that deliberately pass through collision
 * must use {@link #replaceForcedPath(Deque)} or {@link #addForcedStep(Direction)} explicitly.
 * Immobilization is enforced here for every mob before consuming steps, including human players. This prevents
 * existing or directly queued paths from bypassing the freeze checks in player input and navigation.
 *
 * @author lare96
 * @author Graham
 */
public final class WalkingQueue {

    /**
     * How many of its last steps a mob may walk back to rejoin a path that was computed from where it stood before
     * them.
     */
    private static final int MAX_WALK_BACK = 8;

    /**
     * A bounded route prepared without changing its queue, ready to install from its original position.
     *
     * @author lare96
     */
    public static final class PlannedPath {

        private final Position start;
        private final List<Position> steps;
        private final boolean forced;

        private PlannedPath(Position start, List<Position> steps, boolean forced) {
            this.start = start;
            this.steps = List.copyOf(steps);
            this.forced = forced;
        }

        public Position getStart() {
            return start;
        }

        public List<Position> getSteps() {
            return steps;
        }

        public boolean isForced() {
            return forced;
        }
    }

    /**
     * The mob that owns this walking queue.
     */
    private final Mob mob;

    /**
     * Whether movement is currently locked for this mob.
     * <p>
     * When locked, all queued steps are cleared and no movement is processed.
     */
    private boolean locked;

    /**
     * Whether the current path should be processed as a running path.
     * <p>
     * When true, up to two steps will be processed per cycle (if run energy allows it), unless {@link #invertRun}
     * inverts it for the current path.
     */
    private boolean running;

    /**
     * Whether the current path inverts {@link #running}, as a Ctrl click does: a walking mob runs it and a running
     * mob walks it. It belongs to the path: clearing the queue, queueing any other path, finishing the path, running
     * out of run energy on it, or changing the running mode turns it off. The saved run setting never changes.
     */
    private boolean invertRun;

    /**
     * Whether scripted transport suspends run energy depletion and restoration.
     */
    private boolean runEnergySuspended;

    /**
     * Whether the current scripted path deliberately crosses collision. Movement restrictions still apply.
     */
    private boolean forced;

    /**
     * The deque of upcoming steps to process for this mob.
     * <p>
     * This represents the forward walking path. Each position is a tile the mob will move to in order as {@link #process()}
     * is called every cycle.
     */
    private final Deque<Position> current = new ArrayDeque<>();

    /**
     * The deque of previously visited steps for this mob.
     * <p>
     * History is used when queuing a new path that starts on a tile the mob recently walked through. In that case, the
     * queue can "backtrack" using this history to smoothly splice the new path into the old one without teleporting
     * or snapping.
     */
    private final Deque<Position> history = new ArrayDeque<>();

    /**
     * The tile the mob stood on before the oldest step in {@link #history}, or {@code null} while there is none.
     */
    private Position historyStart;

    /**
     * The last individual step and the follow destination seen before it changed this tick.
     * This trail survives replacements of the walking queue and remains valid during idle ticks.
     */
    private Position lastStepFrom;
    private Position lastStepTo;
    private Position followPositionBeforeWalking;
    private Position movementStart;
    private long lastStepTick = -1;

    /**
     * Pending click-to-move search, allocated only for a player who needs a detour.
     */
    private ClickRouteQueue clickRoutes;

    /**
     * Creates a new {@link WalkingQueue} for the specified mob.
     *
     * @param mob The owning mob.
     */
    public WalkingQueue(Mob mob) {
        this.mob = mob;
    }

    /**
     * Processes this walking queue for a single game cycle.
     * <p>
     * This method:
     * <ol>
     *     <li>Aborts if the mob is immobilized, movement-locked, or a stationary NPC, clearing the queue.</li>
     *     <li>Consumes one step as the walking step, updating the mob's walking direction.</li>
     *     <li>If the path is run (see {@link #isRunningPath()}) and the player has enough run energy, consumes a
     *         second step as the running step, updating the mob's running direction.</li>
     *     <li>Updates the mob's position and maintains the history of visited tiles.</li>
     *     <li>Depletes or restores run energy for players as appropriate.</li>
     * </ol>
     */
    public void process() {
        // Apply the movement restriction at execution, regardless of how the path was queued.
        boolean isNpc = mob instanceof Npc;
        if ((isNpc && mob.asNpc().isStationary()) || mob.getStatus().isImmobilized() || locked) {
            clear();
            mob.setWalkingDirection(Direction.NONE);
            mob.setRunningDirection(Direction.NONE);
            incrementRunEnergy();
            return;
        }
        if(mob instanceof Bot botController && (botController.isBot() || botController.isAutomationActive())) {
            // Close bot windows while moving without interrupting the weak navigation action.
            Bot bot = mob.asPlr().asBot();
            if(!current.isEmpty()) {
                // Without interrupting actions, or the navigation that is moving the bot would be stopped.
                bot.getOverlays().closeWindows(false);
            }
        }

        Position currentStep = mob.getPosition();
        int plane = mob.getZ();

        Position nextStep = current.poll();
        if (nextStep == null) {
            // No steps to process this cycle.
            invertRun = false;
            mob.setWalkingDirection(Direction.NONE);
            mob.setRunningDirection(Direction.NONE);
            incrementRunEnergy();
            return;
        }

        if (!isAdjacent(currentStep, nextStep)) {
            clear();
            mob.setWalkingDirection(Direction.NONE);
            mob.setRunningDirection(Direction.NONE);
            incrementRunEnergy();
            return;
        }
        if (exitInstance(nextStep.setZ(plane))) return;

        // Process a single step.
        Direction firstStepDir = Direction.between(currentStep, nextStep);
        if (!allowsStep(currentStep.setZ(plane), firstStepDir)) {
            clearSteps();
            mob.setWalkingDirection(Direction.NONE);
            mob.setRunningDirection(Direction.NONE);
            incrementRunEnergy();
            return;
        }
        recordStep(currentStep, nextStep.setZ(plane));
        mob.setLastDirection(firstStepDir);
        mob.setWalkingDirection(firstStepDir);
        currentStep = nextStep;

        if (isNpc) {
            // Move its collision before checking a second step that could turn back into its old footprint.
            mob.setPosition(currentStep.setZ(plane));
        }

        // A second step is charged only after it passes validation. Keep it queued if energy runs out.
        nextStep = isRunningPath() ? current.peek() : null;
        if (nextStep != null && !forced && mob instanceof Player player &&
                player.getControllers().stopsRunningOn(currentStep.setZ(plane))) {
            nextStep = null;
        }
        if (nextStep != null) {
            if (!isAdjacent(currentStep, nextStep)) {
                clear();
                mob.setRunningDirection(Direction.NONE);
                mob.setPosition(currentStep.setZ(plane));
                incrementRunEnergy();
                return;
            }
            Position destination = nextStep.setZ(plane);
            boolean leavingInstance = mob instanceof Player player && player.getDynamicMap() != null &&
                    !player.getDynamicMap().contains(destination);
            Direction nextStepDir = Direction.between(currentStep, nextStep);
            if (!leavingInstance && !allowsStep(currentStep.setZ(plane), nextStepDir)) {
                clearSteps();
                mob.setRunningDirection(Direction.NONE);
                mob.setPosition(currentStep.setZ(plane));
                incrementRunEnergy();
                return;
            }
            if (decrementRunEnergy()) {
                if (exitInstance(destination)) return;
                current.poll();
                recordStep(currentStep.setZ(plane), destination);
                mob.setLastDirection(nextStepDir);
                mob.setRunningDirection(nextStepDir);
                currentStep = nextStep;
            } else {
                mob.setRunningDirection(Direction.NONE);
                incrementRunEnergy();
            }
        } else {
            mob.setRunningDirection(Direction.NONE);
            incrementRunEnergy(); // Restore run energy while not running.
        }

        if (current.isEmpty()) {
            invertRun = false;
        }
        mob.setPosition(currentStep.setZ(plane));
    }

    /**
     * Leaves a private map through its controller before a queued step enters an unmapped tile.
     * This runs before collision checks, since unmapped space is deliberately blocked.
     *
     * @param destination The next walking or running tile.
     * @return Whether this step exited the instance and ended movement processing.
     */
    private boolean exitInstance(Position destination) {
        if (mob instanceof Player player && player.getDynamicMap() != null &&
                !player.getDynamicMap().contains(destination)) {
            player.getDynamicMap().remove(player);
            clear();
            mob.setWalkingDirection(Direction.NONE);
            mob.setRunningDirection(Direction.NONE);
            return true;
        }
        return false;
    }

    /**
     * Adds a pre-computed path to this walking queue.
     * <p>
     * Intermediate tiles are filled in without pathfinding. Each step is checked against live collision when consumed.
     * Use {@link WalkingNavigator#navigate(Position, boolean)} to find a route around obstacles. A null or empty path
     * clears the existing path, including any forced movement mode.
     *
     * @param path The path to walk as a sequence of absolute {@link Position} tiles.
     */
    public void replacePath(Deque<Position> path) {
        replacePath(path, false);
    }

    /**
     * Prepares the same interpolated route as a replacement, including any recent movement it must retrace.
     * The queue, history and supplied waypoints remain unchanged, including when a step is rejected. Both the
     * history search and the resulting route are bounded by {@code maxSteps}.
     *
     * @param path The compressed waypoints.
     * @param forced Whether the route ignores history and collision when installed.
     * @param maxSteps The maximum history entries to inspect and route steps to retain.
     * @param accepts The check for each directed edge of the route.
     * @return The immutable route, or empty if its budget or an edge check failed.
     */
    public Optional<PlannedPath> planPath(Deque<Position> path, boolean forced, int maxSteps,
                                          BiPredicate<Position, Position> accepts) {
        return planPath(path, forced, !forced, maxSteps, accepts);
    }

    /**
     * Prepares a route computed from the mob's current position without replaying earlier movement.
     *
     * @param path The compressed waypoints.
     * @param maxSteps The maximum number of steps to retain.
     * @param accepts The check for each directed edge of the route.
     * @return The immutable route, or empty if its budget or an edge check failed.
     */
    public Optional<PlannedPath> planPathFromCurrent(Iterable<Position> path, int maxSteps,
                                                    BiPredicate<Position, Position> accepts) {
        return planPath(path, false, false, maxSteps, accepts);
    }

    private Optional<PlannedPath> planPath(Iterable<Position> path, boolean forced, boolean retrace, int maxSteps,
                                          BiPredicate<Position, Position> accepts) {
        checkArgument(maxSteps >= 0, "maxSteps < 0");
        Position start = mob.getPosition();
        Position[] previous = {start};
        List<Position> steps = new ArrayList<>();
        boolean accepted = visitPath(start, history, path, retrace, maxSteps, next -> {
            Position step = next.setZ(start.getZ());
            if (steps.size() >= maxSteps || !accepts.test(previous[0], step)) {
                return false;
            }
            steps.add(step);
            previous[0] = step;
            return true;
        });
        return accepted ? Optional.of(new PlannedPath(start, steps, forced)) : Optional.empty();
    }

    /**
     * Installs an already prepared route without consulting history again. Earlier actions may have cleared the
     * queue since it was prepared; a change of position or plane instead discards the route.
     *
     * @param path The prepared route.
     * @return Whether the mob is still at the route's starting position.
     */
    public boolean replacePlannedPath(PlannedPath path) {
        clear();
        if (!mob.getPosition().equals(path.start)) {
            return false;
        }
        forced = path.forced && !path.steps.isEmpty();
        current.addAll(path.steps);
        return true;
    }

    /**
     * Queues a scripted crossing that deliberately ignores terrain, wall and mob collision. Locks, immobilization,
     * stationary NPCs and private-map exits still apply. Previous movement history is discarded so the crossing follows
     * only its supplied positions. Ordinary paths queued later restore collision checks.
     * A null or empty path clears the existing path and forced movement mode.
     *
     * @param path The scripted crossing as absolute positions.
     */
    public void replaceForcedPath(Deque<Position> path) {
        replacePath(path, true);
    }

    /**
     * Installs a path that was computed from {@code start} for a mob that has walked on since. The first waypoint
     * of a path is reached in a straight line that no pathfinder checked from anywhere but {@code start}. If that
     * line is blocked from where the mob stands now, the mob retraces its recent steps to {@code start} if those
     * steps are still clear. If neither join is possible, the queue is cleared.
     *
     * @param start The tile the path was computed from.
     * @param path The path as waypoints.
     */
    void replaceDriftedPath(Position start, Deque<Position> path) {
        if (path != null && !path.isEmpty() && !unblocked(mob.getPosition(), path.peekFirst())) {
            Deque<Position> joined = new ArrayDeque<>();
            if (walkBack(start, joined)) {
                joined.addAll(path);
            }
            path = joined;
        }
        // Discard history before interpolation so addFirst uses the join that passed collision checks.
        clear();
        replacePath(path);
    }

    /**
     * Collects the recent steps the mob can still walk in reverse, newest first, back to the given tile.
     *
     * @param tile The tile to walk back to.
     * @param steps Receives the tiles to walk, ending on {@code tile}.
     * @return Whether the mob can reach {@code tile} within {@link #MAX_WALK_BACK} reverse steps.
     */
    private boolean walkBack(Position tile, Deque<Position> steps) {
        Position newer = mob.getPosition();
        if (!newer.equals(history.peekLast())) {
            return false;
        }
        Iterator<Position> previous = history.descendingIterator();
        previous.next();
        boolean pastHistory = false;
        while (steps.size() < MAX_WALK_BACK && !pastHistory) {
            Position older;
            if (previous.hasNext()) {
                older = previous.next();
            } else {
                older = historyStart;
                pastHistory = true;
            }
            if (older == null || older.getZ() != newer.getZ() || !isAdjacent(newer, older) ||
                    !collisionAllows(newer, Direction.between(newer, older))) {
                break;
            }
            steps.add(older);
            if (older.equals(tile)) {
                return true;
            }
            newer = older;
        }
        steps.clear();
        return false;
    }

    /**
     * Determines if live collision lets the mob walk the straight line that is filled in between two tiles.
     *
     * @param from The tile the line starts on.
     * @param to The tile the line ends on.
     * @return {@code true} if every step of the line is allowed.
     */
    private boolean unblocked(Position from, Position to) {
        Position[] last = {from};
        return visitSegment(from, to, next -> {
            Position step = next.setZ(from.getZ());
            if (!collisionAllows(last[0], Direction.between(last[0], step))) {
                return false;
            }
            last[0] = step;
            return true;
        });
    }

    /**
     * Replaces the path and the collision mode together.
     *
     * @param path The path to queue.
     * @param forced Whether the scripted path deliberately crosses collision.
     */
    private void replacePath(Deque<Position> path, boolean forced) {
        discardClickRoute();
        if (path == null || path.isEmpty()) {
            clear();
            return;
        }
        if (forced) {
            clear();
        }
        this.forced = forced;
        addFirst(path.poll());
        for (; ; ) {
            Position nextPosition = path.poll();
            if (nextPosition == null) {
                break;
            }
            add(nextPosition);
        }
    }

    /**
     * Adds a single step in the specified direction to this walking queue.
     * <p>
     * The step is checked against live collision when consumed, using the mob's size and routing strategy.
     *
     * @param direction The direction to step from the mob's current position.
     */
    public void addStep(Direction direction) {
        discardClickRoute();
        forced = false;
        addFirst(mob.getPosition().translate(1, direction));
    }

    /**
     * Queues exactly one scripted step that deliberately crosses collision. Previous movement history is discarded;
     * movement restrictions still apply.
     *
     * @param direction The direction of the scripted step.
     */
    public void addForcedStep(Direction direction) {
        clear();
        forced = true;
        addFirst(mob.getPosition().translate(1, direction));
    }

    /**
     * Replaces the route with up to one tick of direct steps toward the follow destination.
     * If a diagonal is blocked, try its cardinal components against live collision.
     *
     * @return The last queued step, to identify any remaining steps when the action ends.
     */
    Position queueDirectSteps(Position destination) {
        clear();
        Position from = mob.getPosition();
        int limit = running ? 2 : 1;
        for (int i = 0; i < limit && !from.equals(destination); i++) {
            Direction direction = directDirection(from, destination);
            if (direction == Direction.NONE) {
                break;
            }
            from = from.translate(1, direction);
            current.addLast(from);
        }
        return current.peekLast();
    }

    private Direction directDirection(Position from, Position destination) {
        Direction direction = Direction.between(from, destination);
        if (allowsStep(from, direction)) {
            return direction;
        }
        if (direction.isDiagonal()) {
            for (Direction component : Direction.diagonalComponents(direction)) {
                if (allowsStep(from, component)) {
                    return component;
                }
            }
        }
        return Direction.NONE;
    }

    /**
     * Returns the pending click route queue, creating it on the first deferred click.
     *
     * @return The player's click route queue.
     */
    public ClickRouteQueue clickRoutes() {
        if (clickRoutes == null) {
            clickRoutes = new ClickRouteQueue();
        }
        return clickRoutes;
    }

    /**
     * Polls the deferred click after processing the current tick's client input.
     */
    public void processClickRoute() {
        if (clickRoutes != null) {
            clickRoutes.process();
        }
    }

    /**
     * Discards a deferred click superseded by newer input or an explicit movement reset.
     */
    public void discardClickRoute() {
        if (clickRoutes != null) {
            clickRoutes.clear();
        }
    }

    /**
     * Detects a step that would send a moving player backward while their destination is ahead or to the side.
     *
     * @param step The proposed first tile.
     * @param target The requested endpoint.
     * @return Whether to avoid using this join for the click.
     */
    public boolean isBackwardJoin(Position step, Position target) {
        Position position = mob.getPosition();
        if (!position.equals(lastStepTo) || mob.getWorld().getCurrentTick() - lastStepTick > 1) {
            return false;
        }
        int dx = position.getX() - lastStepFrom.getX();
        int dy = position.getY() - lastStepFrom.getY();
        int stepProgress = dx * (step.getX() - position.getX()) + dy * (step.getY() - position.getY());
        int targetProgress = dx * (target.getX() - position.getX()) + dy * (target.getY() - position.getY());
        return stepProgress < 0 && targetProgress >= 0;
    }

    /**
     * Clears both the current and previous steps for this walking queue.
     * <p>
     * After calling this, the mob will remain stationary until new steps are queued.
     */
    public void clear() {
        discardClickRoute();
        clearSteps();
    }

    private void clearSteps() {
        current.clear();
        history.clear();
        historyStart = null;
        forced = false;
        invertRun = false;
    }

    /**
     * Clears both queued movement and the follow trail after placing the mob outside the walking queue.
     */
    public void resetAfterPlacement() {
        clear();
        lastStepFrom = null;
        lastStepTo = null;
        followPositionBeforeWalking = null;
        movementStart = null;
        lastStepTick = -1;
    }

    /**
     * Preserves the pre-movement follow tile on the first successful step of the tick.
     * A second running step updates the trail without changing the view seen by other players this tick.
     */
    private void recordStep(Position from, Position to) {
        if (history.isEmpty()) {
            historyStart = from;
        }
        history.add(to);
        if (mob instanceof Player) {
            long tick = mob.getWorld().getCurrentTick();
            if (lastStepTick != tick) {
                followPositionBeforeWalking = previousStepFrom(from);
                movementStart = from;
                lastStepTick = tick;
            }
            lastStepFrom = from;
            lastStepTo = to;
        }
    }

    /**
     * Returns the follow destination regardless of whether this player has already walked this tick.
     */
    Position getFollowPosition() {
        Position position = mob.getPosition();
        if (position.equals(lastStepTo) && lastStepTick == mob.getWorld().getCurrentTick()) {
            return followPositionBeforeWalking;
        }
        return previousStepFrom(position);
    }

    /**
     * Returns the tile a player started walking from this tick, including before both steps of a run.
     * A placement or a later position change invalidates the trail.
     *
     * @return The starting tile, or {@code null} if no walking steps apply to this player this tick.
     */
    public Position getMovementStartThisTick() {
        return lastStepTick == mob.getWorld().getCurrentTick() && mob.getPosition().equals(lastStepTo)
                ? movementStart : null;
    }

    /**
     * Checks whether a player has movement queued or has already stepped this tick.
     * Using both states keeps a final walking step from depending on mob processing order.
     *
     * @return Whether player movement is active this tick.
     */
    public boolean isPlayerMoving() {
        return !isEmpty() || getMovementStartThisTick() != null;
    }

    /**
     * A player without a walking trail is approached from one tile west.
     */
    private Position previousStepFrom(Position position) {
        return position.equals(lastStepTo) ? lastStepFrom : position.translate(1, Direction.WEST);
    }

    /**
     * Returns the exact queued tile when there is only one pending step.
     * The returned object can be used to release just that step on cancellation.
     */
    public Position getSingleStep() {
        return current.size() == 1 ? current.peekFirst() : null;
    }

    /**
     * Cancels an owned single step if it has not executed or been replaced.
     */
    public void cancelSingleStep(Position step) {
        if (step != null && step == getSingleStep()) {
            clear();
        }
    }

    /**
     * Cancels only the route whose last step is still the one owned by the finishing action.
     */
    void cancelPathEndingAt(Position step) {
        if (step != null && current.peekLast() == step) {
            clear();
        }
    }

    /**
     * Returns the number of remaining queued tiles in this walking queue.
     *
     * @return The amount of remaining steps.
     */
    public int size() {
        return current.size();
    }

    /**
     * Returns whether there are no remaining steps in this walking queue.
     *
     * @return {@code true} if this walking queue is empty, otherwise {@code false}.
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Adds an initial step to this walking queue, potentially backtracking through the movement history.
     * <p>
     * Semantics:
     * <ul>
     *     <li>Clears the current queue.</li>
     *     <li>Walks backwards through {@link #history} until it finds the requested tile, collecting the intermediate
     *     tiles used to reach that point.</li>
     *     <li>If the tile is found in history, replays those backtracked steps into {@link #current} so the mob can
     *     smoothly walk back to that tile and then continue from there.</li>
     *     <li>If the tile is not found in history, simply starts a new path from that tile.</li>
     * </ul>
     *
     * @param step The first step of the new path.
     */
    private void addFirst(Position step) {
        current.clear();
        invertRun = false;
        visitPath(mob.getPosition(), history, List.of(step), true, Integer.MAX_VALUE, next -> {
            current.add(next);
            return true;
        });
        history.clear();
        historyStart = null;
    }

    /**
     * Adds a non-initial step to this walking queue.
     * <p>
     * The supplied position is an absolute destination tile. If that destination is more than one tile away from the
     * last queued step, this method will fill in all intermediate tiles so that the resulting path is continuous.
     *
     * @param next The next step to add, as an absolute position.
     */
    private void add(Position next) {
        Position last = current.peekLast();
        if (last == null) {
            last = mob.getPosition();
        }
        visitSegment(last, next, step -> {
            current.add(step);
            return true;
        });
    }

    /**
     * Visits a replacement route without consuming either its waypoints or its movement history.
     */
    private static boolean visitPath(Position start, Deque<Position> history, Iterable<Position> path,
                                     boolean retrace, int maxHistorySteps, Predicate<Position> visitor) {
        if (path == null) {
            return true;
        }
        Iterator<Position> waypoints = path.iterator();
        if (!waypoints.hasNext()) {
            return true;
        }
        Position first = waypoints.next();
        Position last = start;
        int backtrackSize = 0;
        if (retrace && start.equals(history.peekLast())) {
            Iterator<Position> previous = history.descendingIterator();
            Position newer = start;
            int inspected = 0;
            while (previous.hasNext()) {
                if (inspected == maxHistorySteps) {
                    return false;
                }
                Position older = previous.next();
                if (older.getZ() != start.getZ() || (inspected > 0 && !isAdjacent(newer, older))) {
                    break;
                }
                inspected++;
                if (older.getX() == first.getX() && older.getY() == first.getY()) {
                    backtrackSize = inspected;
                    break;
                }
                newer = older;
            }
        }
        if (backtrackSize > 0) {
            Iterator<Position> previous = history.descendingIterator();
            for (int index = 0; index < backtrackSize; index++) {
                Position step = previous.next();
                if (!visitSegment(last, step, visitor)) {
                    return false;
                }
                last = step;
            }
        } else {
            if (!visitSegment(last, first, visitor)) {
                return false;
            }
            last = first;
        }
        while (waypoints.hasNext()) {
            Position step = waypoints.next();
            if (!visitSegment(last, step, visitor)) {
                return false;
            }
            last = step;
        }
        return true;
    }

    /**
     * Visits every adjacent tile of one interpolated segment, stopping immediately if a tile is rejected.
     */
    private static boolean visitSegment(Position last, Position next, Predicate<Position> visitor) {
        int nextX = next.getX();
        int nextY = next.getY();
        int deltaX = nextX - last.getX();
        int deltaY = nextY - last.getY();

        int max = Math.max(Math.abs(deltaX), Math.abs(deltaY));

        for (int count = 0; count < max; count++) {
            if (deltaX < 0) {
                deltaX++;
            } else if (deltaX > 0) {
                deltaX--;
            }

            if (deltaY < 0) {
                deltaY++;
            } else if (deltaY > 0) {
                deltaY--;
            }
            if (!visitor.test(new Position(nextX - deltaX, nextY - deltaY))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Determines if the mob may take an ordinary step against live collision, including its current size and routing
     * strategy. An explicit scripted path bypasses only this collision check.
     *
     * @param from The tile the step is taken from.
     * @param direction The direction of the step.
     * @return {@code true} if the step is allowed.
     */
    private boolean allowsStep(Position from, Direction direction) {
        return forced || collisionAllows(from, direction);
    }

    /**
     * Determines if live collision lets the mob take a step, for its current size and routing strategy.
     *
     * @param from The tile the step is taken from.
     * @param direction The direction of the step.
     * @return {@code true} if nothing blocks the step.
     */
    private boolean collisionAllows(Position from, Direction direction) {
        return mob.getWorld().getCollisionManager()
                .traversable(from, mob.getType(), direction, mob.size(), mob.getRouteStrategy());
    }

    /**
     * Rejects a queued tile that became stale after the mob's position changed outside this queue.
     *
     * @param from The mob's current tile.
     * @param to The queued tile.
     * @return Whether the tiles are exactly one walking step apart.
     */
    private static boolean isAdjacent(Position from, Position to) {
        return Math.max(Math.abs(from.getX() - to.getX()), Math.abs(from.getY() - to.getY())) == 1;
    }

    /**
     * Depletes run energy for a player if they are running.
     * <p>
     * The depletion rate is based on the player's carried weight and current Agility level (see
     * {@link #drainRate(double, int)}). If run energy reaches zero, this method will:
     * <ul>
     *     <li>Set the player's run energy to {@code 0}.</li>
     *     <li>Disable running on the player.</li>
     *     <li>Walk the rest of a path that a Ctrl click made a running path. The player's run setting was off for such
     *     a path, so disabling it changes nothing.</li>
     * </ul>
     * Administrators and developers run for free: their energy is kept full instead.
     *
     * @return {@code true} if the player still has run energy remaining and can continue running, otherwise {@code false}.
     */
    private boolean decrementRunEnergy() {
        if (runEnergySuspended || mob.getType() != EntityType.PLAYER) {
            return true;
        }
        Player player = (Player) mob;
        if (player.getRights().compareTo(PlayerRights.ADMINISTRATOR) >= 0) {
            player.setRunEnergy(100.0, true);
            return true;
        }
        if (player.getRunEnergy() <= 0.0) {
            player.setRunning(false);
            invertRun = false;
            return false;
        }
        double newValue = player.getRunEnergy() -
                drainRate(player.getWeight(), player.skill(Skill.AGILITY).getLevel());
        if (newValue <= 0.0) {
            player.setRunEnergy(0.0, true);
            player.setRunning(false);
            invertRun = false;
            return false;
        }
        player.setRunEnergy(newValue, true);
        return true;
    }

    /**
     * The run energy drained in one running tick, in percent, by the Old School RuneScape formula of January 2025:
     * {@code (60 + 67 * weight / 64) * (1 - agilityLevel / 300)} hundredths of a percent, rounded down, with the weight
     * held between 0 and 64 kg. Boosted and drained levels count. At 0 kg a full bar lasts 170 running ticks at level 1
     * and 250 at level 99; at 64 kg or more, 80 and 118.
     *
     * @param weight The player's carried weight, in kilograms.
     * @param agilityLevel The player's current Agility level.
     * @return The percentage drained.
     */
    static double drainRate(double weight, int agilityLevel) {
        double clamped = Math.max(0.0, Math.min(weight, 64.0));
        // Divides last, so that a whole number of units is not rounded down to the one below.
        return Math.floor((60 + 67 * clamped / 64) * (300 - agilityLevel) / 300) / 100.0;
    }

    /**
     * Restores run energy for a player while they are not running.
     * <p>
     * The restoration rate is based on the player's current Agility level (see {@link #restoreRate(int)}). Run energy
     * is clamped to a maximum of {@code 100.0}.
     */
    private void incrementRunEnergy() {
        if (runEnergySuspended || mob.getType() != EntityType.PLAYER)
            return;
        Player player = mob.asPlr();

        double runEnergy = player.getRunEnergy();
        if (runEnergy >= 100.0) {
            return;
        }

        double newValue = runEnergy + restoreRate(player.skill(Skill.AGILITY).getLevel());
        newValue = Math.min(newValue, 100.0);

        player.setRunEnergy(newValue, true);
    }

    /**
     * The run energy restored in one tick, in percent: {@code agilityLevel / 10 + 15} hundredths of a percent, with
     * the division rounded down. Boosted and drained levels count. A full bar takes 667 ticks at level 1 and 417 at 99.
     *
     * @param agilityLevel The player's current Agility level.
     * @return The percentage restored.
     */
    static double restoreRate(int agilityLevel) {
        return (agilityLevel / 10 + 15) / 100.0;
    }

    /**
     * Suspends run energy changes for transport, allowing movement at running speed even with no energy.
     *
     * @param suspended Whether run energy changes from movement are suspended.
     */
    public void setRunEnergySuspended(boolean suspended) {
        runEnergySuspended = suspended;
    }

    /**
     * Determines if the mob runs. A Ctrl clicked path inverts this; see {@link #isRunningPath()}.
     *
     * @return {@code true} if the running mode is on, {@code false} otherwise.
     */
    public boolean isRunning() {
        return running;
    }

    /**
     * Sets whether the current path should be treated as a running path.
     * <p>
     * When enabled, {@link #process()} will attempt to consume up to two tiles per cycle, subject to available run
     * energy.
     *
     * <p>
     * A change ends the Ctrl click inversion of the current path, so the new mode applies to the rest of it: a player
     * who Ctrl clicks to run and then turns run on keeps running.
     *
     * @param running {@code true} to enable running, {@code false} to disable.
     */
    public void setRunning(boolean running) {
        if (this.running != running) {
            invertRun = false;
        }
        this.running = running;
    }

    /**
     * Determines if the current path inverts the running mode, as a Ctrl click does.
     *
     * @return {@code true} if a walking mob runs this path and a running mob walks it.
     */
    public boolean isInvertRun() {
        return invertRun;
    }

    /**
     * Inverts the running mode for the queued path only, as a Ctrl click does: a walking mob runs it, spending run
     * energy, and a running mob walks it. The running mode itself and the player's saved run setting are not changed.
     * The inversion ends with the path: when the queue is cleared, another path is queued, the path is finished, or run
     * energy runs out on it. It also ends when the running mode changes. Call this after queueing the path; with
     * nothing queued it has no effect.
     * <p>
     * Following ({@link #queueDirectSteps(Position)}) queues a new path every tick, so it always uses the running mode.
     *
     * @param invertRun {@code true} to invert the running mode for the queued path.
     */
    public void setInvertRun(boolean invertRun) {
        this.invertRun = invertRun && !current.isEmpty();
    }

    /**
     * Determines if the current path is run: the running mode, inverted if the path was Ctrl clicked.
     *
     * @return {@code true} if up to two steps are taken per cycle, run energy allowing.
     */
    public boolean isRunningPath() {
        return running != invertRun;
    }

    /**
     * Returns whether movement is currently locked for this mob.
     *
     * @return {@code true} if movement is locked, otherwise {@code false}.
     */
    public boolean isLocked() {
        return locked;
    }

    /**
     * Locks or unlocks movement for this mob.
     * <p>
     * When movement is locked:
     * <ul>
     *     <li>All queued steps and history are cleared.</li>
     *     <li>{@link #process()} will not move the mob until it is unlocked.</li>
     * </ul>
     *
     * @param locked {@code true} to lock movement and clear the queue, {@code false} to unlock.
     */
    public void setLocked(boolean locked) {
        if (locked) {
            clear();
        }
        this.locked = locked;
    }
}
