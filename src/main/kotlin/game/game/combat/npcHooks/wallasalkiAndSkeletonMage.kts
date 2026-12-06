package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.attack.MagicCombatAttack
import io.luna.game.model.mob.combat.damage.CombatDamage
import io.luna.game.model.mob.combat.damage.CombatDamageRequest
import io.luna.game.model.mob.combat.damage.CombatDamageType

/**
 * A magic attack with the NPC's own attack animation and maximum hit. It has no projectile or graphics.
 */
fun plainSpell(npc: Npc, other: Mob) = object : MagicCombatAttack<Npc>(
    npc, other, Animation(npc.combatDef().attackAnimation), null, null, null, null, null,
    npc.combatDef().attackSpeed, 10) {

    override fun calculateDamage(other: Mob): CombatDamage =
        CombatDamageRequest.Builder(attacker, other, CombatDamageType.MAGIC)
            .setBaseMaxHit(attacker.combatDef().maximumHit).build().resolve()
}

// Waterbirth Island wallasalkis and the level 83 skeleton mages only attack with magic.
combat(2457, 2884, 3851) {
    attack { plainSpell(npc, other) }
}
