package engine.combat

import api.predef.*
import game.content.gertrudesCat.GertrudesCat
import io.luna.game.event.*
import io.luna.game.event.impl.NpcClickEvent.AttackNpcEvent
import game.content.christmasCrisis.ChristmasConfrontation
import game.content.christmasCrisis.PublicAntiSanta
import io.luna.game.event.impl.PlayerClickEvent.PlayerFirstClickEvent
import io.luna.game.event.impl.UseSpellEvent.MagicOnNpcEvent
import io.luna.game.event.impl.UseSpellEvent.MagicOnPlayerEvent
import io.luna.game.model.*
import io.luna.game.model.def.*
import io.luna.game.model.mob.*
import io.luna.game.model.mob.interact.*

/**
 * Resolves the interaction policy for a normal Attack click, which replaces a pending manual cast.
 *
 * The target must be a [Mob]. For valid combat targets, this method determines the player's next attack, stores it as
 * the player's first queued attack, and returns that attack's interaction policy.
 *
 * @param plr The player initiating combat.
 * @param target The entity being targeted for combat.
 * @return The interaction policy required to engage the target with the resolved first attack.
 * @throws IllegalStateException If `target` is not a [Mob].
 */
fun getInteraction(plr: Player, target: Entity): InteractionPolicy {
    if (target is Mob) {
        plr.combat.magic.selectedSpell = CombatSpellDefinition.NONE
        val nextAttack = plr.combat.getNextAttack(target)
        plr.combat.firstAttack = nextAttack
        return nextAttack.interactionPolicy
    } else {
        throw IllegalStateException("Combat target must always be a Mob.")
    }
}

/**
 * Resolves an untrusted manual combat spell id without mutating the current combat selection.
 *
 * Unknown ids, the no-spell sentinel, and spells from another spellbook are ignored. Rune and level requirements
 * remain checked at execution, so this does not change manual casting's equipment rules.
 *
 * @param player The player whose spellbook must contain the spell.
 * @param spellId The client-supplied spell id.
 * @return A spell from the current spellbook, or null when the request is invalid.
 */
fun validManualSpell(player: Player, spellId: Int): CombatSpellDefinition? {
    val spell = CombatSpellDefinition.ALL[spellId].orElse(null) ?: return null
    return spell.takeIf { it != CombatSpellDefinition.NONE && it.spellbook == player.spellbook }
}

// "Attack" context menu option on players.
on(PlayerFirstClickEvent::class, EventPriority.HIGH, interaction = { plr, target ->
    if (plr.contextMenu.contains(OPTION_ATTACK)) getInteraction(plr, target) else InteractionPolicy.STANDARD_SIZE
}) {
    if (plr.contextMenu.contains(OPTION_ATTACK) && plr.combat.isAttackable && targetPlr.combat.isAttackable) {
        plr.combat.attack(targetPlr)
    }
}

// Use magic spell on player.
on(MagicOnPlayerEvent::class, EventPriority.HIGH, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF) {
    val spell = validManualSpell(plr, spellId)
    if (spell != null && plr.combat.isAttackable && targetPlr.combat.isAttackable) {
        plr.combat.magic.selectedSpell = spell
        plr.combat.firstAttack = plr.combat.getNextAttack(targetPlr)
        plr.combat.attack(targetPlr)
    }
}

// The 377 client sends the attack slot's packet for Fluffs' "Stroke" action.
on(AttackNpcEvent::class, EventPriority.HIGH, interaction = { plr, target ->
    if (target is Npc && target.id == GertrudesCat.FLUFFS) InteractionPolicy.STANDARD_SIZE
    else getInteraction(plr, target)
}) {
    if (targetNpc.id == GertrudesCat.FLUFFS) {
        GertrudesCat.approach(plr, targetNpc, pickUp = false)
    } else if (targetNpc.combat.isAttackable) {
        plr.combat.attack(targetNpc)
    }
}

// Both Anti-Santa fighters use the first action slot. Let combat pursuit handle any movement.
for (id in listOf(PublicAntiSanta.ID, ChristmasConfrontation.FIGHTER)) {
    npc1(id, InteractionPolicy.UNSPECIFIED_BIF, focus = false) {
        if (targetNpc.combat.isAttackable) {
            plr.combat.magic.selectedSpell = CombatSpellDefinition.NONE
            plr.combat.attack(targetNpc)
        }
    }
}

// Use magic spell on NPC.
on(MagicOnNpcEvent::class, EventPriority.HIGH, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF) {
    val spell = validManualSpell(plr, spellId)
    if (spell != null && targetNpc.combat.isAttackable) {
        plr.combat.magic.selectedSpell = spell
        plr.combat.firstAttack = plr.combat.getNextAttack(targetNpc)
        plr.combat.attack(targetNpc)
    }
}
