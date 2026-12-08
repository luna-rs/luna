package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.MagicCombatAttack

fun cast(npc: Npc, other: Mob, spell: CombatSpell): MagicCombatAttack<Npc> {
    val definition = spell.def
    return object : MagicCombatAttack<Npc>(
        npc, other, Animation(npc.combatDef().attackAnimation), definition.startGraphic,
        definition.projectile, definition.endGraphic, definition.endSound, spell,
        npc.combatDef().attackSpeed, 10) {

        override fun spellMaxHit(): Int = attacker.combatDef().maximumHit

        override fun getNpcAttackSound(): Int =
            attacker.combatDef().attackSound.takeIf { it >= 0 } ?: super.getNpcAttackSound()
    }
}

combat(2457, 2884) {
    attack { cast(npc, other, CombatSpell.WATER_WAVE) }
}

combat(3851) {
    attack { cast(npc, other, CombatSpell.FIRE_STRIKE) }
}
