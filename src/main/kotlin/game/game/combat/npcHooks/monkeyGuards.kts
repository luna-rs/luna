package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import game.player.Sound
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Animation.AnimationPriority
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.interact.InteractionPolicy

/**
 * The temple guards beat their chests to recover hitpoints in place of a melee attack.
 *
 * @author lare96
 */
class MonkeyGuardHealAttack(npc: Npc, victim: Mob) :
    CombatAttack<Npc>(npc, victim, InteractionPolicy.STANDARD_SIZE, npc.combatDef().attackSpeed) {

    override fun attack() {
        attacker.health = minOf(attacker.health + 25, attacker.totalHealth)
        attacker.animation(Animation(1405, AnimationPriority.HIGH))
        (victim as? Player)?.playSound(Sound.GORILLA_BEATCHEST)
    }

    override fun calculateDamage(other: Mob): CombatDamage = CombatDamageRequest.effect(attacker, other).resolve()
}

// Both level 167 gorilla variants can heal on their melee turn.
combat(1459, 1460) {
    // The healing turn has the same reach and delay as the standard melee attack.
    attack = {
        if (npc.health in 1..25) MonkeyGuardHealAttack(npc, other) else default()
    }
}
