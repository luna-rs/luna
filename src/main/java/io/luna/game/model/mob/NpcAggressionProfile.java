package io.luna.game.model.mob;

import io.luna.game.model.Position;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Defines how an {@link Npc} determines whether a potential target should be considered aggressive toward.
 * <p>
 * Each profile combines:
 * <ul>
 *     <li>An {@link NpcAggressionPolicy} describing the aggression rule to apply.</li>
 *     <li>A tolerance window, in minutes, that can be used when evaluating player aggression immunity.</li>
 *     <li>Optional hunt distance and visibility requirements for acquiring new targets.</li>
 * </ul>
 *
 * @author lare96
 */
public final class NpcAggressionProfile {

    /**
     * Enumerates the supported aggression rules for an NPC.
     */
    public enum NpcAggressionPolicy {

        /**
         * The NPC is always aggressive when other aggression checks pass.
         */
        ALWAYS,

        /**
         * The NPC is aggressive only when combat-level-based aggression rules allow it.
         */
        COMBAT_LEVEL,

        /**
         * The NPC is aggressive unless the target is protected by wearing a Saradomin item.
         */
        WEARING_SARADOMIN,

        /**
         * The NPC is aggressive unless the target is protected by wearing a Guthix item.
         */
        WEARING_GUTHIX,

        /**
         * The NPC is aggressive unless the target is protected by wearing a Zamorak item.
         */
        WEARING_ZAMORAK,

        /**
         * Hunts completed Mage Arena participants unless they wear this mage's matching cape and staff.
         */
        MAGE_ARENA,

        /**
         * Bandits attack players carrying Saradomin or Zamorak equipment or fighting a nearby bandit.
         */
        CARRYING_SARADOMIN_OR_ZAMORAK
    }

    /**
     * The aggression rule used by this profile.
     */
    private final NpcAggressionPolicy policy;

    /**
     * The tolerance duration, in minutes, associated with this profile.
     * <p>
     * This is typically used for aggression timeout behavior, such as the period after which an NPC may stop
     * automatically aggressing a player who has remained in the area.
     */
    private final int toleranceMinutes;

    /**
     * Hunt radius in tiles. A value of -1 uses the legacy defaults and zero disables automatic hunting.
     */
    private final int huntRange;

    /**
     * Whether the NPC requires line of sight to acquire a new target.
     */
    private final boolean lineOfSight;

    /**
     * Creates a new NPC aggression profile.
     *
     * @param policy The aggression rule to apply.
     * @param toleranceMinutes The aggression tolerance duration, in minutes.
     */
    public NpcAggressionProfile(NpcAggressionPolicy policy, int toleranceMinutes) {
        this(policy, toleranceMinutes, -1, false);
    }

    /**
     * Creates an aggression profile with explicit target acquisition settings.
     *
     * @param policy The aggression rule to apply.
     * @param toleranceMinutes The aggression tolerance duration, in minutes.
     * @param huntRange The hunt radius, or -1 to use the existing default.
     * @param lineOfSight Whether acquisition requires a clear line of sight.
     */
    public NpcAggressionProfile(NpcAggressionPolicy policy, int toleranceMinutes, int huntRange, boolean lineOfSight) {
        checkArgument(huntRange >= -1 && huntRange <= Position.VIEWING_DISTANCE,
                "Invalid NPC hunt range: %s", huntRange);
        this.policy = policy;
        this.toleranceMinutes = toleranceMinutes;
        this.huntRange = huntRange;
        this.lineOfSight = lineOfSight;
    }

    /**
     * Returns the aggression rule used by this profile.
     *
     * @return The aggression policy.
     */
    public NpcAggressionPolicy getPolicy() {
        return policy;
    }

    /**
     * Returns the aggression tolerance duration, in minutes.
     *
     * @return The tolerance duration.
     */
    public int getToleranceMinutes() {
        return toleranceMinutes;
    }

    /**
     * @return The configured hunt radius, or -1 to use the default.
     */
    public int getHuntRange() {
        return huntRange;
    }

    /**
     * @return Whether acquisition requires a clear line of sight.
     */
    public boolean requiresLineOfSight() {
        return lineOfSight;
    }
}
