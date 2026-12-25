package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import api.predef.*
import api.predef.ext.*
import engine.combat.status.hooks.PoisonStatusEffect
import io.luna.game.model.mob.Player

/**
 * The chance that a spider's bite poisons without doing damage, even through Protect from Melee.
 */
val POISON_CHANCE = 1 of 10

/**
 * The spiders of Ape Atoll and the dungeon under it.
 */
combat(1473) {
    attack {
        melee {
            if (other is Player && rand(POISON_CHANCE)) {
                other.status.add(PoisonStatusEffect(other, npc.combatDef().poisonSeverity))
            }
            it // Damage is unchanged.
        }
    }
}
