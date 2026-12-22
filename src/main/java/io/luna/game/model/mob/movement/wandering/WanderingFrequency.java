package io.luna.game.model.mob.movement.wandering;

import io.luna.util.Rational;

/**
 * Represents how frequently a wandering action should attempt to move a mob.
 * <p>
 * Each frequency value is backed by a {@link Rational} chance that can be used with random roll utilities (for
 * example {@code RandomUtils.roll(Rational)}). Higher frequencies correspond to higher chances of attempting movement
 * on a given tick.
 *
 * @author lare96
 */
public enum WanderingFrequency {

    /**
     * Low chance of attempting to wander.
     */
    SLOW(Rational.UNCOMMON, new Rational(1, 24)),

    /**
     * Default chance of attempting to wander.
     */
    NORMAL(Rational.COMMON, new Rational(1, 8)),

    /**
     * High chance of attempting to wander.
     */
    FAST(Rational.VERY_COMMON, new Rational(1, 4)),

    /**
     * Always attempts to wander when conditions allow.
     */
    RAPID(Rational.ALWAYS, Rational.ALWAYS);

    /**
     * The underlying chance used to decide whether a wander attempt occurs.
     */
    private final Rational chance;

    /**
     * The chance each tick that a strolling mob picks a new tile to walk to.
     */
    private final Rational strollChance;

    /**
     * Creates a new wandering frequency with the given chances.
     *
     * @param chance The chance associated with this frequency.
     * @param strollChance The chance each tick that a strolling mob picks a new tile to walk to.
     */
    WanderingFrequency(Rational chance, Rational strollChance) {
        this.chance = chance;
        this.strollChance = strollChance;
    }

    /**
     * Returns the chance associated with this wandering frequency.
     *
     * @return The {@link Rational} chance value.
     */
    public Rational getChance() {
        return chance;
    }

    /**
     * Returns the chance each tick that a mob using {@link DumbWanderingAction} picks a new tile to walk to.
     *
     * @return The {@link Rational} chance value.
     */
    public Rational getStrollChance() {
        return strollChance;
    }
}
