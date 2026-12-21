package io.luna.game.model.mob.interact;

import io.luna.game.action.Action;
import io.luna.game.action.ActionPhase;
import io.luna.game.action.ActionState;
import io.luna.game.action.ActionType;
import io.luna.game.event.impl.GroundItemClickEvent.PickupItemEvent;
import io.luna.game.event.impl.InteractableEvent;
import io.luna.net.client.ClientPacketValidator;
import io.luna.game.event.impl.NpcClickEvent;
import io.luna.game.event.impl.NpcClickEvent.AttackNpcEvent;
import io.luna.game.event.impl.PlayerClickEvent.PlayerFirstClickEvent;
import io.luna.game.event.impl.UseSpellEvent.MagicOnNpcEvent;
import io.luna.game.event.impl.UseSpellEvent.MagicOnPlayerEvent;
import io.luna.game.model.Direction;
import io.luna.game.model.Entity;
import io.luna.game.model.EntityState;
import io.luna.game.model.Position;
import io.luna.game.model.collision.CollisionManager;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerContextMenuOption;
import io.luna.game.model.object.GameObject;
import io.luna.game.model.object.ObjectDirection;
import io.luna.game.model.object.ObjectType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * An {@link Action} that advances a player toward an interaction target and executes matched interaction listeners
 * once the target becomes reachable.
 * <p>
 * This action owns the standard interaction flow for reach-based events:
 * <ol>
 *     <li>the player begins interacting with a target {@link Entity}</li>
 *     <li>listeners are checked each cycle against their {@link InteractionPolicy}</li>
 *     <li>once one or more listeners become reachable, optional corrective movement is requested</li>
 *     <li>combat and pickup listeners execute immediately; other listeners use a delayed interaction action</li>
 * </ol>
 * <p>
 * Listeners are evaluated in their existing order. The first satisfied concrete policy becomes the authoritative
 * trigger for that reach cycle, and any other listeners matched in the same cycle are executed under that same
 * interaction result.
 * <p>
 * This action executes in {@link ActionPhase#INTERACTION}, before outgoing combat. After an actual walking step,
 * {@link #runAfterMovement()} may retry reach without advancing the action counter a second time.
 *
 * @author lare96
 */
public final class InteractionAction extends Action<Player> {

    /**
     * Bounds server path searches while an NPC continues to wander during one click.
     */
    private static final int MAX_NPC_REROUTES = 3;

    /**
     * A one-tick action that executes deferred interaction listeners after the parent interaction has been prepared.
     * <p>
     * This action is used to finalize an interaction on the next cycle, optionally preserving or clearing the
     * player's walking queue beforehand.
     */
    private final class DelayedInteractionAction extends Action<Player> {

        /**
         * The interaction listeners waiting to be executed.
         */
        private final List<InteractionActionListener> pending;

        /**
         * Indicates whether the player moved as part of reaching the interaction.
         * <p>
         * When {@code false}, the walking queue is cleared before the interaction listeners are executed.
         */
        private final boolean moved;
        private final InteractableEvent expectedEvent;
        private final Entity expectedTarget;
        private final boolean validateClientInput;

        /**
         * Creates a new delayed interaction action.
         *
         * @param pending The interaction listeners to execute when this action runs.
         * @param moved {@code true} if the player moved before the interaction was performed, otherwise {@code false}.
         */
        public DelayedInteractionAction(List<InteractionActionListener> pending, boolean moved) {
            super(InteractionAction.this.mob, ActionType.STRONG, true, 1);
            this.pending = pending;
            this.moved = moved;
            expectedEvent = event;
            expectedTarget = target;
            validateClientInput = clientInput;
        }

        @Override
        public boolean run() {
            if (validateClientInput && (expectedEvent != event || expectedTarget != target ||
                    !sameNpcTarget() || !ClientPacketValidator.allowsInteraction(mob, expectedEvent))) {
                return true;
            }
            if (!moved) {
                mob.getWalking().clear();
            }
            mob.interact(expectedTarget);
            for (InteractionActionListener listener : pending) {
                if (!validateClientInput || stillReached(listener.getPolicy(), expectedTarget)) {
                    executeListener(listener, this);
                }
            }
            return true;
        }

        @Override
        public void onFinished() {
            mob.getCombat().finishFirstAttack(this);
        }
    }

    /**
     * The most recent interaction event for this action.
     * <p>
     * This provides the interaction context and the backing target reference for this action.
     */
    private InteractableEvent event;
    private boolean clientInput;

    public void setClientInput(boolean clientInput) {
        this.clientInput = clientInput;
    }

    /**
     * The current entity being interacted with.
     * <p>
     * This target is used for reach checks, corrective movement, and final interaction execution.
     */
    private Entity target;
    private int targetNpcId;
    private int targetNpcSpawn;

    /**
     * The listeners still waiting to be satisfied for this interaction.
     */
    private List<InteractionActionListener> listeners;
    /**
     * Whether a stationary interaction has already received its initial retry before reporting failure.
     */
    private boolean retry;

    /**
     * The position of the last reach attempt, or {@code null} before the first attempt.
     * A post-movement retry is needed only after the player has changed position.
     */
    private Position lastAttemptPosition;

    /**
     * The last NPC tile used for the client route or for a server reroute.
     */
    private Position routedNpcPosition;

    /**
     * Whether this NPC attack was pending while the player still had walking steps.
     */
    private boolean followedNpcAttackRoute;

    private int npcReroutes;
    private CompletableFuture<Void> npcRoute;

    /**
     * @return {@link ActionPhase#INTERACTION}, before listeners can establish outgoing combat.
     */
    @Override
    public ActionPhase getPhase() {
        return ActionPhase.INTERACTION;
    }

    /**
     * Retries reach after the player has moved since the previous attempt.
     *
     * @return {@code true} if the repeated interaction attempt finishes, otherwise {@code false}.
     */
    @Override
    public boolean runAfterMovement() {
        return !mob.getPosition().equals(lastAttemptPosition) && run();
    }
    /**
     * Creates a new {@link InteractionAction}.
     *
     * @param player The interacting player.
     * @param listeners The listeners to evaluate while resolving this interaction.
     * @param target The initial interaction target.
     * @param event The interaction event that supplies the interaction context.
     */
    public InteractionAction(Player player, List<InteractionActionListener> listeners, Entity target, InteractableEvent event) {
        super(player, ActionType.WEAK, true, 1);
        this.listeners = new ArrayList<>(listeners);
        this.target = target;
        captureNpcTarget();
        this.event = event;
        routedNpcPosition = target instanceof Npc ? target.getPosition() : null;
        claimFirstAttack(this);
    } // todo navigation action can handle most of this?

    @Override
    public void onSubmit() {
        try {
            // Interrupt any other weak actions so this interaction takes precedence.
            mob.getActions().getAll(ActionType.WEAK).forEach(action -> {
                if (!(action instanceof InteractionAction)) {
                    action.interrupt();
                }
            });

            // For mobs, set the interaction focus immediately on them.
            if (target instanceof Mob) {
                mob.interact(target);
            }

            // Run the action once instantly.
            if (run()) {
                interrupt();
            }
        } catch (RuntimeException | Error failure) {
            // Submission runs before queue insertion, so a failed listener has no later queue cleanup pass.
            try {
                interrupt();
            } catch (RuntimeException | Error cleanupFailure) {
                if (cleanupFailure != failure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
    }

    /**
     * Advances this interaction attempt by one cycle.
     * <p>
     * Each remaining listener is evaluated against the current interaction state:
     * <ul>
     *     <li>{@link InteractionType#UNSPECIFIED} listeners execute immediately and are removed</li>
     *     <li>reachable listeners are queued and removed for post-reach execution</li>
     * </ul>
     * <p>
     * If one or more listeners are reached, they are handled with
     * {@link #onReached(boolean, boolean, InteractionPolicy, List)}.
     * If nothing is reached and the player is no longer walking, the interaction fails through {@link #onStanding()}.
     *
     * @return {@code true} if this action has completed, otherwise {@code false}.
     */
    @Override
    public boolean run() {
        if (clientInput && (!sameNpcTarget() || !ClientPacketValidator.allowsInteraction(mob, event))) return true;
        lastAttemptPosition = mob.getPosition();
        if (listeners.isEmpty()) {
            mob.sendMessage("Nothing interesting happens.");
            return true;
        }

        if (event instanceof PlayerFirstClickEvent && mob.getContextMenu().contains(PlayerContextMenuOption.ATTACK)) {
            // CombatAction owns pursuit and checks attack reach. A client route can end at a moving player's old tile.
            // Dispatch the whole click so unrelated, filtered challenge listeners cannot leave a pending reach failure.
            mob.getWalking().clear();
            List<InteractionActionListener> pending = new ArrayList<>(listeners);
            listeners.clear();
            pending.forEach(listener -> executeListener(listener, this));
            return true;
        }

        boolean npcAttack = event instanceof AttackNpcEvent;
        boolean normalNpcClick = target instanceof Npc && event instanceof NpcClickEvent && !npcAttack;
        if (normalNpcClick && !isLocalNpc((Npc) target)) {
            return true;
        }

        CollisionManager collisionManager = mob.getWorld().getCollisionManager();

        InteractionPolicy trigger = null;
        List<InteractionActionListener> pending = new ArrayList<>();
        Iterator<InteractionActionListener> it = listeners.iterator();
        while (it.hasNext()) {
            InteractionActionListener listener = it.next();
            InteractionPolicy policy = listener.getPolicy();
            if (policy.getType() == InteractionType.UNSPECIFIED) {
                // Listener has no policy, run irrespective of interaction code.
                executeListener(listener, this);
                it.remove();
                continue;
            }
            if (collisionManager.reached(mob, target, policy)) {
                // We've reached a listener with a satisfied policy, queue it for later.
                if (trigger == null) {
                    trigger = policy;
                }
                pending.add(listener);
                it.remove();
            }
        }

        if (!pending.isEmpty()) {
            cancelNpcRoute();
            boolean instantEvent = event instanceof AttackNpcEvent || event instanceof PlayerFirstClickEvent ||
                    event instanceof MagicOnNpcEvent || event instanceof MagicOnPlayerEvent || event instanceof PickupItemEvent;
            onReached(target instanceof Mob, instantEvent, trigger, pending);
            return true;
        }
        if (listeners.isEmpty()) {
            return true;
        }
        if (!mob.getWalking().isEmpty()) {
            if (npcAttack) {
                followedNpcAttackRoute = true;
            }
            return false;
        }
        if (npcRoute != null && !npcRoute.isDone()) {
            return false;
        }
        if (!retry) {
            retry = true;
            return false;
        }
        if (target instanceof Npc npc && (normalNpcClick || followedNpcAttackRoute && isLocalNpc(npc)) &&
                rerouteNpc(npc, listeners.getFirst().getPolicy())) {
            return false;
        }
        onStanding();
        return true;
    }

    private void captureNpcTarget() {
        if (target instanceof Npc npc) {
            targetNpcId = npc.getId();
            targetNpcSpawn = npc.getSpawnCount();
        }
    }

    private boolean sameNpcTarget() {
        return !(target instanceof Npc npc) ||
                npc.getId() == targetNpcId && npc.getSpawnCount() == targetNpcSpawn;
    }

    private boolean stillReached(InteractionPolicy policy, Entity target) {
        if (policy.getType() == InteractionType.UNSPECIFIED) return true;
        var collision = mob.getWorld().getCollisionManager();
        return collision.reached(mob, target, policy);
    }

    private boolean isLocalNpc(Npc npc) {
        return npc.getState() == EntityState.ACTIVE && npc.isAlive() && mob.getPosition().isViewable(npc.getPosition());
    }

    /**
     * Replaces an exhausted route when the NPC has moved. The first attack route can already be stale
     * at packet dispatch, before the server records the NPC tile.
     */
    private boolean rerouteNpc(Npc npc, InteractionPolicy policy) {
        Position position = npc.getPosition();
        boolean firstAttackReroute = followedNpcAttackRoute && npcReroutes == 0;
        if ((!firstAttackReroute && position.equals(routedNpcPosition)) || npcReroutes >= MAX_NPC_REROUTES ||
                mob.getWalking().isLocked() || mob.getStatus().isImmobilized() || mob.getNavigator().isActive()) {
            return false;
        }
        routedNpcPosition = position;
        npcReroutes++;
        npcRoute = mob.getNavigator().walkToNpcInteraction(npc, policy);
        return true;
    }

    private void cancelNpcRoute() {
        if (npcRoute != null) {
            npcRoute.cancel(false);
            npcRoute = null;
        }
    }

    /**
     * Handles a successful reach cycle for this interaction.
     * <p>
     * Any required corrective movement is requested first. Combat and pickup events invoke their matched
     * listeners immediately; other events defer their listeners through the strong
     * {@link DelayedInteractionAction} so the walking step can finish first.
     *
     * @param isMob {@code true} if the target is a {@link Mob}.
     * @param combatEvent Whether the event uses immediate combat or pickup listener execution.
     * @param trigger The authoritative interaction policy that was satisfied first for this reach cycle.
     * @param pending The listeners to execute once the interaction is finalized.
     */
    private void onReached(boolean isMob, boolean combatEvent, InteractionPolicy trigger, List<InteractionActionListener> pending) {
        boolean moved = moveBeforeInteract(isMob, trigger);

        if (getState() == ActionState.INTERRUPTED) {
            // We're immobilized but need movement to interact, end the action and short-circuit.
            return;
        }

        if (combatEvent) {
            if (!moved) {
                mob.getWalking().clear();
            }
            pending.forEach(listener -> executeListener(listener, this));
        } else {
            DelayedInteractionAction deferred = new DelayedInteractionAction(pending, moved);
            mob.getCombat().transferFirstAttack(this, deferred);
            if (!mob.getActions().submitIfAbsent(deferred)) {
                mob.getCombat().finishFirstAttack(deferred);
            }
        }
    }

    @Override
    public void onFinished() {
        cancelNpcRoute();
        mob.getCombat().finishFirstAttack(this);
    }

    /**
     * Claims any attack prepared while resolving this interaction's listener policy.
     *
     * @param owner The action whose lifetime bounds the prepared attack.
     */
    private void claimFirstAttack(Action<?> owner) {
        if (target instanceof Mob targetMob) {
            mob.getCombat().claimFirstAttack(owner, targetMob);
        }
    }

    /**
     * Executes a listener and associates any manual-spell preparation it creates with its owning action.
     *
     * @param listener The reached listener.
     * @param owner The action executing the listener.
     */
    private void executeListener(InteractionActionListener listener, Action<?> owner) {
        try {
            listener.getAction().run();
        } finally {
            claimFirstAttack(owner);
        }
    }

    /**
     * Performs any final movement adjustments required before the interaction executes.
     * <p>
     * This only applies to close {@link InteractionType#SIZE} interactions with distance {@code 1} against mobs or
     * size-{@code 1} entities, and for bots against any entity. In that case, diagonal adjacency may be corrected by
     * stepping to a cardinal tile, and standing on the same tile may be corrected by stepping away. Diagonal adjacency
     * to an object is measured against its whole footprint. A reached multi-tile mob already has valid
     * footprint contact, so diagonal southwest anchors do not require correction.
     * Ordinary immobilization prevents only a required corrective step; it does not reject an already-reached
     * cardinal interaction that needs no movement.
     *
     * @param isMob {@code true} if the target is a {@link Mob}.
     * @param trigger The interaction policy that triggered the reach.
     * @return {@code true} if corrective movement was started, otherwise {@code false}.
     */
    private boolean moveBeforeInteract(boolean isMob, InteractionPolicy trigger) {
        boolean moved = false;
        if (target instanceof GameObject && ((GameObject) target).getObjectType().getId() < ObjectType.DEFAULT.getId()) {
            // Walls and wall decorations can be used from their own tile, so there's nothing to correct.
            return false;
        }
        if ((isMob || mob.isBot() || target.size() == 1) && trigger.getType() == InteractionType.SIZE &&
                trigger.getDistance() == 1) {
            Position current = mob.getPosition();
            Position closest = getClosestTargetTile();
            Set<Direction> directions = isMob && target.size() > 1 ? Set.of() : getClosestNESW(closest);
            boolean diagonal = !directions.isEmpty() && closest.isWithinDistance(current, 1);
            boolean needsMovement = diagonal || target.getPosition().equals(current);
            if (needsMovement && mob.getStatus().isImmobilized()) {
                interrupt();
                return false;
            }
            if (diagonal) {
                /*
                 * We are diagonal to the target: walk one step to the closest cardinal (NESW) tile so the player
                 * is no longer standing diagonally adjacent.
                 */
                for (Direction dir : directions) {
                    if (mob.getNavigator().step(dir)) {
                        break;
                    }
                }
                moved = true;
            } else if (target.getPosition().equals(current)) {
                /*
                 * We are standing on top of the entity's tile. Move one step in a random NESW direction to get off
                 * the tile before interacting.
                 */
                mob.getNavigator().stepRandom(false);
                moved = true;
            }
        }
        return moved;
    }

    /**
     * Handles the case where the player has stopped walking without reaching the target.
     * <p>
     * This usually indicates that no valid route exists to satisfy any remaining interaction listeners.
     */
    private void onStanding() {
        mob.sendMessage("I can't reach that!");
    }

    /**
     * Returns the target tile closest to the player. For a multi-tile object, this is the tile of its rotated
     * footprint nearest the player, so a player beside any of its tiles isn't treated as diagonal to its anchor.
     * Every other target is its own tile.
     *
     * @return The closest target tile.
     */
    private Position getClosestTargetTile() {
        Position anchor = target.getPosition();
        if (!(target instanceof GameObject)) {
            return anchor;
        }
        GameObject object = (GameObject) target;
        ObjectType type = object.getObjectType();
        if (type != ObjectType.DEFAULT && type != ObjectType.DIAGONAL_DEFAULT && type != ObjectType.GROUND_DECORATION) {
            return anchor;
        }
        ObjectDirection direction = object.getDirection();
        boolean rotated = direction == ObjectDirection.NORTH || direction == ObjectDirection.SOUTH;
        int sizeX = Math.max(1, rotated ? object.sizeY() : object.sizeX());
        int sizeY = Math.max(1, rotated ? object.sizeX() : object.sizeY());
        Position from = mob.getPosition();
        int x = Math.max(anchor.getX(), Math.min(from.getX(), anchor.getX() + sizeX - 1));
        int y = Math.max(anchor.getY(), Math.min(from.getY(), anchor.getY() + sizeY - 1));
        return new Position(x, y, anchor.getZ());
    }

    /**
     * Returns the cardinal directions that best approximate the direction from the player to the target.
     * <p>
     * When the player is diagonally adjacent to the target, this returns the two relevant cardinal
     * directions used for corrective stepping. Otherwise, an empty set is returned.
     *
     * @param closest The target tile closest to the player.
     * @return The candidate cardinal directions for diagonal correction.
     */
    private Set<Direction> getClosestNESW(Position closest) {
        Direction direction = Direction.between(mob.getPosition(), closest);
        switch (direction) {
            case SOUTH_WEST:
                return Set.of(Direction.SOUTH, Direction.WEST);
            case SOUTH_EAST:
                return Set.of(Direction.SOUTH, Direction.EAST);
            case NORTH_WEST:
                return Set.of(Direction.NORTH, Direction.WEST);
            case NORTH_EAST:
                return Set.of(Direction.NORTH, Direction.EAST);
        }
        return Set.of();
    }

    /**
     * Replaces the remaining listeners for this action.
     *
     * @param newListeners The new listener list.
     */
    public void setListeners(List<InteractionActionListener> newListeners) {
        listeners = new ArrayList<>(newListeners);
    }

    /**
     * @return The backing interaction event.
     */
    public InteractableEvent getEvent() {
        return event;
    }

    /**
     * Sets the backing interaction event.
     *
     * @param event The new interaction event.
     */
    public void setEvent(InteractableEvent event) {
        this.event = event;
    }

    /**
     * Sets the current interaction target. This begins a new reach attempt, so the standing retry is reset.
     *
     * @param target The new interaction target.
     */
    public void setTarget(Entity target) {
        cancelNpcRoute();
        mob.getCombat().finishFirstAttack(this);
        this.target = target;
        captureNpcTarget();
        routedNpcPosition = target instanceof Npc ? target.getPosition() : null;
        followedNpcAttackRoute = false;
        npcReroutes = 0;
        claimFirstAttack(this);
        retry = false;
    }

    /**
     * @return The interaction target.
     */
    public Entity getTarget() {
        return target;
    }
}
