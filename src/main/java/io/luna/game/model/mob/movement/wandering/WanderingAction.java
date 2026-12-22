package io.luna.game.model.mob.movement.wandering;

import io.luna.game.action.Action;
import io.luna.game.action.ActionType;
import io.luna.game.model.Entity;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;

/**
 * An {@link Action} that drives passive wandering behaviour for a {@link Mob}.
 * <p>
 * Wandering actions are processed on a fixed delay and repeatedly attempt to move the mob only when it is idle. A mob
 * will only wander if it is not in combat, has no queued walking steps, is not currently interacting, and is
 * not locked.
 * <p>
 * All wandering actions use {@link ActionType#SOFT}, execute instantly on the first cycle, and then repeat every
 * {@code 3} ticks unless the implementation asks for another delay.
 *
 * @author lare96
 */
public abstract class WanderingAction extends Action<Mob> {

    /**
     * The configured wandering frequency for this action.
     */
    protected final WanderingFrequency frequency;

    /**
     * Creates a new {@link WanderingAction}.
     *
     * @param mob The mob assigned to this wandering action.
     * @param frequency The wandering frequency that controls how this action should behave.
     */
    public WanderingAction(Mob mob, WanderingFrequency frequency) {
        this(mob, frequency, 3);
    }

    /**
     * Creates a new {@link WanderingAction} that repeats after {@code delay} ticks.
     *
     * @param mob The mob assigned to this wandering action.
     * @param frequency The wandering frequency that controls how this action should behave.
     * @param delay The ticks between two executions.
     */
    WanderingAction(Mob mob, WanderingFrequency frequency, int delay) {
        super(mob, ActionType.SOFT, true, delay);
        this.frequency = frequency;
    }

    @Override
    public final void onSubmit() {
        if (mob.isWandering()) {
            // Mob is already wandering.
            interrupt();
        } else {
            mob.setWandering(true);
        }
    }

    @Override
    public final boolean run() {
        if (mob instanceof Npc npc && npc.getCombat().isRetreating()) {
            return false;
        }
        if (!mob.isWandering()) {
            return true;
        } else if (!mob.getCombat().inCombat() && mob.getCombat().getTarget() == null && mob.getWalking().isEmpty() &&
                !mob.isLocked() && !isOccupied()) {
            wander();
        }
        return false;
    }

    /**
     * Returns whether the mob is busy with whatever it faces. An NPC faces a player who talked to it, and turns away
     * once the player is further off than the other side of a shop counter.
     */
    private boolean isOccupied() {
        Entity facing = mob.getInteractingWith();
        if (facing == null) {
            return false;
        }
        if (mob instanceof Npc && facing instanceof Player && !facing.isWithinDistance(mob, mob.size() + 1)) {
            mob.interact(null);
            return false;
        }
        return true;
    }

    @Override
    public final void onFinished() {
        // Reset wandering flag so we can schedule again in the future.
        mob.setWandering(false);
    }

    /**
     * Performs one wandering step or decision for the assigned mob.
     * <p>
     * Implementations define the specific wandering behaviour, such as random step selection, bounded roaming, or
     * path-based idle movement.
     */
    public abstract void wander();
}
