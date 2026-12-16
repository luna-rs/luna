package engine.combat.status.hooks

import api.combat.npc.NpcCombatHandler
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.combat.status.StatusEffect
import engine.combat.status.StatusEffectType
import game.content.randomEvents.RandomEventDamage
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Hit.HitType
import io.luna.game.model.mob.varp.Varp
import kotlin.math.max

/**
 * Periodic poison damage status effect.
 *
 * Poison runs every `30` ticks. Players take damage using the current severity before it decreases; NPCs decrease
 * severity before calculating damage. This preserves the player's final one-damage tick and the separate NPC cadence.
 * The effect ends when poison severity reaches zero or when the mob has active antipoison.
 * NPC combat registrations can prevent lethal poison for creatures that require a finishing item, even before
 * an ordinary hit prepares them for execution. Random event poison uses the same HP floor as the initial hit.
 * A poisoned player's client is told through [POISON_VARP], which turns its hitpoints orb green.
 *
 * @param mob The mob affected by poison.
 * @param severity The initial poison severity.
 * @param randomEvent Whether the poison came from a random event.
 * @author lare96
 */
class PoisonStatusEffect @JvmOverloads constructor(mob: Mob, severity: Int, randomEvent: Boolean = false) :
    StatusEffect<Mob>(mob,
                      duration = 30.ticks,
                      type = StatusEffectType.POISONED,
                      refreshable = true) {

    private var ordinarySeverity = if (randomEvent) 0 else severity
    private var randomEventSeverity = if (randomEvent) severity else 0

    companion object {

        /**
         * The varp that tells the client its player is poisoned (`1`) or not (`0`), as in the newer game. The 377 cache
         * defines it, and no interface script, varbit or object reads it.
         */
        const val POISON_VARP = 102

        /**
         * Shows [player]'s client whether the player is poisoned.
         */
        fun showPoisoned(player: Player, poisoned: Boolean) {
            player.sendVarp(Varp(POISON_VARP, if (poisoned) 1 else 0))
        }
    }

    /**
     * Creates a placeholder poison effect for loading saved status data.
     *
     * @param mob The mob this effect will be restored for.
     */
    constructor(mob: Mob) : this(mob, 0)

    /**
     * Raises this effect's remaining severity without restarting its damage countdown.
     *
     * Ordinary and random event poison decay on the same cadence. Each retains its own severity so that
     * event poison cannot increase the damage dealt by ordinary poison below the event HP floor.
     *
     * @param incoming The new poison effect whose severity is being considered.
     * @return Whether the existing severity was increased.
     */
    fun strengthenFrom(incoming: PoisonStatusEffect): Boolean {
        if (incoming.ordinarySeverity <= ordinarySeverity && incoming.randomEventSeverity <= randomEventSeverity) {
            return false
        }
        ordinarySeverity = max(ordinarySeverity, incoming.ordinarySeverity)
        randomEventSeverity = max(randomEventSeverity, incoming.randomEventSeverity)
        return true
    }

    /**
     * @return The remaining poison damage before HP caps, assuming the poison runs to completion.
     */
    fun damageLeft(): Int {
        val strongest = if (mob is Player) max(ordinarySeverity, randomEventSeverity) else ordinarySeverity - 1
        return (1..strongest).sumOf(::damageAt)
    }

    private fun damageAt(severity: Int): Int = if (severity > 0) 1 + (severity - 1) / 5 else 0

    override fun start(restored: Boolean) {
        if (mob is Player) {
            if (!restored) {
                mob.sendMessage("You have been poisoned!")
            }
            showPoisoned(mob, true)
        }
    }

    override fun complete() {
        if (mob is Player) {
            showPoisoned(mob, false)
        }
    }

    override fun run(): Boolean {
        if ((ordinarySeverity <= 0 && randomEventSeverity <= 0) || mob.status.isAntiPoison()) {
            return true
        }
        val damage = damageAt(if (mob is Player) ordinarySeverity else ordinarySeverity - 1)
        val eventTick = randomEventSeverity > 0
        val eventDamage = if (eventTick) RandomEventDamage.cap(mob, damageAt(randomEventSeverity)) else 0
        ordinarySeverity = (ordinarySeverity - 1).coerceAtLeast(0)
        randomEventSeverity = (randomEventSeverity - 1).coerceAtLeast(0)

        val appliedDamage = if (mob is Npc && damage > 0) {
            NpcCombatHandler.capPoisonDamage(mob, damage)
        } else {
            max(damage, eventDamage)
        }
        if (appliedDamage > 0) {
            mob.damage(appliedDamage, HitType.POISON)
        } else if (eventTick) {
            mob.damage(0, HitType.BLOCKED)
        }
        return ordinarySeverity <= 0 && randomEventSeverity <= 0
    }

    override fun load(obj: JsonObject?) {
        if (obj != null && mob is Player) {
            ordinarySeverity = obj.get("severity").asInt
            randomEventSeverity = obj.get("randomEventSeverity")?.asInt ?: 0
        }
    }

    override fun save(): JsonObject? {
        if ((ordinarySeverity > 0 || randomEventSeverity > 0) && mob is Player) {
            val obj = JsonObject()
            obj.addProperty("severity", ordinarySeverity)
            if (randomEventSeverity > 0) obj.addProperty("randomEventSeverity", randomEventSeverity)
            return obj
        }

        return null
    }
}
