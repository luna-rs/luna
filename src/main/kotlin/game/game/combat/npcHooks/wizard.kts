package game.combat.npcHooks

import api.combat.npc.NpcCombatHandler.combat
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.MagicCombatAttack

// Level 9 wizards.
combat(13) {
    attack {
        object : MagicCombatAttack<Npc>(npc, other, CombatSpell.FIRE_STRIKE, npc.combatDef().attackSpeed) {
            override fun spellMaxHit(): Int = attacker.combatDef().maximumHit
        }
    }
}
