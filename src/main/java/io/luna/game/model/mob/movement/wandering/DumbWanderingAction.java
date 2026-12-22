package io.luna.game.model.mob.movement.wandering;

import io.luna.game.model.Direction;
import io.luna.game.model.Position;
import io.luna.game.model.area.Area;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.util.RandomUtils;

/**
 * A {@link WanderingAction} that strolls to random tiles of an {@link Area} without a pathfinder.
 * <p>
 * Every tick there is a chance, set by {@link WanderingFrequency#getStrollChance()}, to pick a new tile anywhere in the
 * area, also while the mob is still on its way to the last one. The mob takes one collision checked step a tick
 * straight towards that tile and waits at whatever blocks it until it picks the next one.
 * <p>
 * This is how Lost City moves its NPCs. It costs little enough for every spawn in the world. Mobs that roam over long
 * distances, around obstacles, need {@link SmartWanderingAction}.
 *
 * @author lare96
 */
public final class DumbWanderingAction extends WanderingAction {

    /**
     * The area that destinations are picked from. An NPC that was drawn out of it walks back in.
     */
    private final Area area;

    /**
     * The tile the mob is walking to, or {@code null} if it stands still.
     */
    private Position destination;

    /**
     * Creates a new {@link DumbWanderingAction}.
     *
     * @param mob The mob that will wander.
     * @param area The bounds of the wander behavior.
     * @param frequency How often to pick a new tile to walk to.
     */
    public DumbWanderingAction(Mob mob, Area area, WanderingFrequency frequency) {
        super(mob, frequency, 1);
        this.area = area;
    }

    @Override
    public void wander() {
        Position position = mob.getPosition();
        if (!(mob instanceof Npc) && !area.contains(position)) {
            return;
        }
        if (RandomUtils.roll(frequency.getStrollChance())) {
            destination = area.randomPosition();
        }
        if (destination == null) {
            return;
        }
        Direction direction = Direction.between(position, destination);
        if (direction == Direction.NONE || position.getZ() != destination.getZ()) {
            destination = null;
            return;
        }
        step(direction);
    }

    /**
     * Takes one collision checked step. A blocked diagonal becomes a horizontal step, or else a vertical one.
     * The step may leave the area, because an NPC outside of it has to cross other tiles to get back.
     */
    private void step(Direction direction) {
        if (mob.getNavigator().step(direction) || !direction.isDiagonal()) {
            return;
        }
        Direction horizontal = direction.getTranslateX() > 0 ? Direction.EAST : Direction.WEST;
        Direction vertical = direction.getTranslateY() > 0 ? Direction.NORTH : Direction.SOUTH;
        if (!mob.getNavigator().step(horizontal)) {
            mob.getNavigator().step(vertical);
        }
    }
}
