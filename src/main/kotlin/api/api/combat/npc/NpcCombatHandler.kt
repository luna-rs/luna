package api.combat.npc

import api.combat.npc.dsl.NpcAttackCombatHookReceiver
import api.combat.npc.dsl.NpcCombatReceiver
import api.combat.npc.dsl.NpcDefenceCombatHookReceiver
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.CombatAction
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.combat.damage.CombatDamageAction
import io.luna.game.model.mob.combat.damage.CombatDamageType
import io.luna.net.msg.out.SoundMessageWriter
import kotlin.reflect.KClass

/**
 * Receiver function used to configure an [NpcCombatReceiver] through the combat DSL.
 */
typealias NpcCombatReceiverFunction = NpcCombatReceiver.() -> Unit

/**
 * Central registry and dispatcher for NPC combat hooks.
 *
 * Hooks can be registered either by exact NPC id or by NPC runtime type. At combat time, this handler resolves the
 * matching receiver and delegates attack or defence behavior to the registered DSL callbacks.
 *
 * Type-based registrations are checked before id-based registrations.
 *
 * @author lare96
 */
object NpcCombatHandler {

    /**
     * Combat hook receivers keyed by NPC runtime type.
     */
    val typeMap = HashMap<KClass<*>, NpcCombatReceiver>()

    /**
     * Combat hook receivers keyed by NPC id.
     */
    val idMap = HashMap<Int, NpcCombatReceiver>()

    /**
     * Registers a combat receiver for one or more NPC ids.
     *
     * A single receiver instance is created, populated by the supplied DSL function, and then stored for each
     * provided id.
     *
     * @param ids The NPC ids that should use the registered combat receiver.
     * @param receiverFunction The DSL function used to configure the receiver.
     */
    fun combat(vararg ids: Int, receiverFunction: NpcCombatReceiverFunction) {
        val receiver = NpcCombatReceiver() // Generate new receiver holder.
        receiverFunction(receiver) // Populate it from script.
        for (id in ids) {
            idMap[id] = receiver // Add it to our map.
        }
    }

    /**
     * Registers a combat receiver for one or more NPC types.
     *
     * A single receiver instance is created, populated by the supplied DSL function, and then stored for each provided
     * type.
     *
     * @param types The NPC types that should use the registered combat receiver.
     * @param receiverFunction The DSL function used to configure the receiver.
     */
    fun combat(vararg types: KClass<in Npc>, receiverFunction: NpcCombatReceiverFunction) {
        val receiver = NpcCombatReceiver() // Generate new receiver holder.
        receiverFunction(receiver) // Populate it from script.
        for (type in types) {
            typeMap[type] = receiver // Add it to our map.
        }
    }

    /**
     * Supplies the combat attack that an NPC should use against a victim.
     *
     * If a registered receiver exists, its attack hook is invoked. Otherwise, the NPC's default combat attack is
     * returned.
     *
     * @param attacker The NPC performing the attack.
     * @param victim The current combat target.
     * @return The resolved combat attack.
     */
    fun supplyAttack(attacker: Npc, victim: Mob): CombatAttack<out Npc> {
        return resolve(attacker) {
            val receiver = NpcAttackCombatHookReceiver(attacker, victim)
            it.attack(receiver) // Invoke attack receiver.
        } ?: attacker.combat.getDefaultAttack(victim) // Otherwise, do default attack.
    }

    /**
     * Determines if an NPC uses standard melee without a reaction that disrupts ordinary pursuit.
     *
     * @param npc The NPC.
     * @return `true` for ordinary melee without a hook that repositions combatants.
     */
    fun usesStandardAttack(npc: Npc): Boolean = resolve(npc) { it.replacesAttack || it.disruptsPursuit } != true

    /**
     * Dispatches the final applied hit through the same type-before-id lookup as other NPC combat hooks.
     * Native NPC delivery calls this after updating health and history, before notifying the source attack.
     */
    fun consumeAppliedDamage(npc: Npc, damage: CombatDamage) {
        resolve(npc) { it.afterDamage(npc, damage) }
    }

    /**
     * Dispatches a newly accepted retaliation with the action that already owns the native encounter. Failed
     * retaliation and ordinary hits in an existing fight never reach this callback.
     */
    fun consumeRetaliation(npc: Npc, enemy: Mob, action: CombatAction) {
        resolve(npc) { it.afterRetaliate(npc, enemy, action) }
    }

    /**
     * Consumes an incoming hit against an NPC and applies any registered defence hook.
     *
     * If a receiver is registered, its defence hook is invoked. When the defence hook provides an animation
     * override, that animation is played. Otherwise, the NPC's default defence behavior is used.
     *
     * @param npc The NPC receiving the hit.
     * @param other The attacking mob.
     * @param action The action that launched the damage.
     */
    fun consumeDefence(npc: Npc, other: Mob, action: CombatDamageAction) {
        var soundId: Int? = npc.combatDef().defendSound.takeIf { it >= 0 }
        resolve(npc) {
            val receiver = NpcDefenceCombatHookReceiver(npc, other, action)
            it.defend(receiver) // Invoke defence receiver, handle defence animation if necessary.
            action.damage = receiver.damage
            soundId = receiver.soundId
            if (receiver.animationId != null) {
                npc.animation(Animation(receiver.animationId!!))
            }
        } ?: npc.combat.handleDefaultDefence(action.damage?.type, action.damage?.rawAmount ?: 0) // Otherwise do default defence.
        val damage = action.damage
        if (other is Player && damage != null && soundId != null &&
            (damage.type == CombatDamageType.MELEE || damage.type == CombatDamageType.RANGED ||
                (damage.type == CombatDamageType.MAGIC && damage.isAccurate && damage.amount.isPresent))) {
            other.queue(SoundMessageWriter(soundId!!, 1, 0))
        }
    }

    /**
     * Resolves the registered combat receiver for an NPC and performs an action with it.
     *
     * Type-based registrations are checked first. If none exists, the handler falls back to an id-based lookup.
     *
     * @param attacker The NPC whose receiver should be resolved.
     * @param action The action to perform with the resolved receiver.
     * @return The result of [action], or `null` if no receiver is registered.
     */
    private fun <T> resolve(attacker: Npc, action: (NpcCombatReceiver) -> T): T? {
        val receiver = typeMap.getOrDefault(attacker::class, idMap[attacker.id])
        if (receiver != null) {
            return action(receiver)
        }
        return null
    }

    /**
     * Returns damage-experience scaling for this NPC's current form, using the existing type/id hook lookup.
     * Ordinary NPCs retain full experience when no override is registered.
     */
    fun damageExperienceMultiplier(npc: Npc): Double = resolve(npc) { it.damageExperienceMultiplier } ?: 1.0

    /**
     * Whether this NPC's current form has a registered defence hook, which may change or cancel a hit when it
     * arrives. Attacks award their combat experience for hits on such an NPC on delivery instead of at launch.
     */
    fun rewritesHits(npc: Npc): Boolean = resolve(npc) { it.defendsHits } ?: false

    /**
     * Limits indirect damage for NPCs whose combat registration requires a separate finishing blow.
     * Uses the same type-before-id lookup as attack and defence hooks, including the NPC's current transformed id.
     * Poison and recoil must not bypass the finishing item; validated execution damage uses its own attributed path.
     *
     * @param npc The receiving NPC.
     * @param amount The requested indirect damage.
     * @return Non-negative damage that leaves at least one hitpoint when a finishing item is required.
     */
    fun capIndirectDamage(npc: Npc, amount: Int): Int {
        val maximum = if (resolve(npc) { it.poisonCanKill } == false) (npc.health - 1).coerceAtLeast(0) else npc.health
        return amount.coerceIn(0, maximum.coerceAtLeast(0))
    }

    /**
     * Retains the native poison entry point while sharing finishing-item protection with other indirect damage.
     */
    fun capPoisonDamage(npc: Npc, amount: Int): Int = capIndirectDamage(npc, amount)
}
