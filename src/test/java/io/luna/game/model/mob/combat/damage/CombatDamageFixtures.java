package io.luna.game.model.mob.combat.damage;

import io.luna.game.model.mob.Mob;

import java.util.OptionalInt;

/**
 * Builds resolved hits with fixed amounts for tests outside this package.
 *
 * @author cbartram
 */
public final class CombatDamageFixtures {

    private CombatDamageFixtures() {
    }

    /**
     * Creates an accurate hit of a fixed amount.
     *
     * @param attacker The attacking mob.
     * @param victim The defending mob.
     * @param type The combat style of the hit.
     * @param amount The damage amount.
     * @return The resolved hit.
     */
    public static CombatDamage hit(Mob attacker, Mob victim, CombatDamageType type, int amount) {
        return new CombatDamage(attacker, victim, type, OptionalInt.of(amount), true);
    }

    /**
     * Creates a magic splash.
     *
     * @param attacker The casting mob.
     * @param victim The target.
     * @return The splashed hit.
     */
    public static CombatDamage splash(Mob attacker, Mob victim) {
        return new CombatDamage(attacker, victim, CombatDamageType.MAGIC, OptionalInt.empty(), false);
    }
}
