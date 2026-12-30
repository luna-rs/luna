package api.combat.specialAttack

import api.combat.specialAttack.dsl.SpecialAttackDataReceiver
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.SpecialAttackType
import io.luna.game.model.mob.combat.damage.CombatDamageType

/**
 * Central registry and entry point for special attack definitions.
 *
 * This object stores all registered special attacks by [SpecialAttackType] and exposes helpers for:
 * - Registering combat special attacks
 * - Registering activation-only special attacks
 * - Retrieving special attack data for a player's current weapon
 */
object SpecialAttackHandler {

    /**
     * All registered special attacks keyed by their weapon special attack type.
     */
    private val specialAttacks = HashMap<SpecialAttackType, SpecialAttackDataReceiver>()

    /**
     * Returns the registered special, or null for unarmed or unregistered weapons.
     */
    fun find(type: SpecialAttackType?): SpecialAttackDataReceiver? = specialAttacks[type]

    /**
     * Registers a combat special attack definition for the specified [SpecialAttackType].
     *
     * The supplied [action] configures a mutable [SpecialAttackDataReceiver], which is then stored and used whenever
     * a player activates the corresponding weapon special attack.
     *
     * If another special attack is already registered for the same [type], it is replaced.
     *
     * @param type The weapon special attack type to register.
     * @param drain The amount of special attack energy drained when used.
     * @param damageType The combat damage type used by this special attack.
     * @param instant `true` if this special should behave as an instant special attack.
     * @param attackBonus A flat bonus applied to the special attack's accuracy.
     * @param strengthBonus A percentage-based bonus applied to damage.
     * @param maxHit An optional base max-hit override.
     * @param attackRollMultiplier A finite, non-negative multiplier in whole-percent increments, such as 1.15.
     * Converted once at registration to an integer percentage for allocation-free combat calculations.
     * @param meleeDefenceBonus Optional stab, slash, or crush defence override for melee attacks.
     * @param action The DSL block used to configure the special attack.
     */
    fun attack(type: SpecialAttackType,
               drain: Int,
               damageType: CombatDamageType = CombatDamageType.MELEE,
               instant: Boolean = false,
               attackBonus: Double = 0.0,
               strengthBonus: Double = 0.0,
               damageBonus: Double = 0.0,
               maxHit: Int? = null,
               attackRollMultiplier: Double = 1.0,
               meleeDefenceBonus: EquipmentBonus? = null,
               action: SpecialAttackDataReceiver.() -> Unit) {
        val scaledPercent = attackRollMultiplier * 100.0
        require(attackRollMultiplier.isFinite() && attackRollMultiplier >= 0.0 && scaledPercent <= Int.MAX_VALUE) {
            "Attack roll multiplier must produce a finite, non-negative Int percentage."
        }
        val roundedPercent = Math.round(scaledPercent)
        // Permit binary representation error, but reject fractional percentage configuration.
        require(kotlin.math.abs(scaledPercent - roundedPercent) <= Math.ulp(scaledPercent) * 2) {
            "Attack roll multiplier must use whole-percent increments."
        }
        val attackRollPercent = roundedPercent.toInt()
        val receiver = SpecialAttackDataReceiver(drain,
                                                 damageType,
                                                 instant,
                                                 attackBonus,
                                                 strengthBonus,
                                                 damageBonus,
                                                 maxHit,
                                                 false,
                                                 attackRollPercent,
                                                 meleeDefenceBonus)
        action(receiver)
        specialAttacks[type] = receiver
    }

    /**
     * Registers an activation-only special attack for the specified [SpecialAttackType].
     *
     * Activation-only specials do not expose the normal combat special attack modifiers. Instead, they execute the
     * supplied [action] directly from the launched callback using the activating [Player] as the receiver.
     *
     * If another special attack is already registered for the same [type], it is replaced.
     *
     * @param type The weapon special attack type to register.
     * @param drain The amount of special attack energy drained when used.
     * @param action The logic to execute when the activation-only special is triggered.
     */
    fun activation(type: SpecialAttackType, drain: Int, action: Player.() -> Unit) {
        // Hide special attack modulators from activation specials.
        val receiver = SpecialAttackDataReceiver(drain = drain,
                                                 activationOnly = true)
        receiver.launchedTransformer = { action(attacker); damage }
        specialAttacks[type] = receiver
    }

    /**
     * Gets the special attack energy drained by the weapon with [id].
     *
     * @param id The weapon id.
     * @return The special attack energy drained.
     * @throws IllegalArgumentException if no special attack is registered for the weapon.
     */
    fun getDrain(id: Int): Int {
        val type = SpecialAttackType.IDS[id]
        return requireNotNull(specialAttacks[type]) { "No receiver for special attack type $type." }.drain
    }

    /**
     * Returns every weapon id registered across all special attack definitions.
     *
     * This flattens the weapon id arrays from each special attack entry into a single list in iteration order.
     * Duplicate ids are **not** preserved if the same weapon id appears in more than one entry.
     *
     * @return A list containing all registered weapon ids.
     */
    fun getAllWeaponIds(): Set<Int> {
        return specialAttacks.keys.flatMap { it.ids }.toSet()
    }
}
