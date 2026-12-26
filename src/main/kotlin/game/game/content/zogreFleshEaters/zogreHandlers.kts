package game.content.zogreFleshEaters

import api.predef.*
import game.content.handInTheSand.HandInTheSand as Sand
import game.content.handInTheSand.SandDialogue
import engine.combat.status.hooks.DiseaseStatusEffect
import engine.combat.status.StatusEffectType
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.interact.InteractionPolicy
import api.combat.death.DeathHookHandler
import api.combat.npc.NpcCombatHandler.combat
import io.luna.game.model.mob.Player
import io.luna.game.model.Position
import io.luna.game.event.impl.LogoutEvent
import api.predef.ext.*
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { ZogreFleshEaters.refresh(plr) }
button(ZogreFleshEaters.JOURNAL_BUTTON) { ZogreFleshEaters.journal(plr) }
npc1(2038) { Investigation.grish(plr) }
npc1(2042) { Investigation.guard(plr) }
fun guildSecretary(player: Player) {
    when (Sand.stage(player)) {
        Sand.IDENTIFY, Sand.SPELL, Sand.RECORDING, Sand.SUPPLIES, Sand.SANDPIT, Sand.RETURN ->
            SandDialogue.wizard(player)
        in Sand.POTION..Sand.QUESTION -> if (!player.inventory.containsAny(Sand.ORB, Sand.ACTIVE_ORB) ||
            Sand.stage(player) == Sand.POTION && 229 in player.inventory) SandDialogue.wizard(player)
            else Investigation.zavistic(player)
        else -> Investigation.zavistic(player)
    }
}

npc1(Sand.ZAVISTIC) { guildSecretary(plr) }
object1(Sand.BELL) { guildSecretary(plr) }
object1(6893) { Tomb.search(plr, 2058, gameObject.position) }
object1(6897) { Tomb.search(plr, 2060, gameObject.position) }
for (id in listOf(6843, 6844, 6845)) {
    object1(id) { Investigation.coffin(plr, false) }
    useItem(946).onObject(id) { Investigation.coffin(plr, true) }
}
for (id in listOf(6846, 6875, 6876, 6877)) {
    object1(id) { Investigation.search(plr, id) }
}
item1(4810) { Investigation.unpack(plr) }
item1(4809) { plr.sendMessage("The torn page describes how to bind a spirit to a black prism.") }
item1(4808) { plr.sendMessage("Something stirs within the smoky black prism.") }
item1(4817) { plr.sendMessage("The book explains how to draw a recognisable portrait with charcoal.") }
item1(4829) { plr.sendMessage("This book calls for humans to drive out all other races.") }
item1(4837) { plr.sendMessage("The book falls open at a torn page about necromancy.") }
useItem(4809).onItem(4837) { plr.sendMessage("The torn edges fit together perfectly!") }

for (id in listOf(6887, 6888, 6889)) {
    object1(id) { Investigation.sithik(plr) }
    useItem(970).onObject(id) { Investigation.draw(plr) }
    useItem(4836).onObject(id) { plr.sendMessage("Sithik refuses. I should try his tea.") }
}
for (id in listOf(4811, 4814, 4815)) {
    useItem(id).onNpc(739) { Investigation.bartender(plr, id) }
}
for (id in listOf(2058, 2060)) {
    DeathHookHandler.addNpcHook(id) {
        death { Tomb.defeated(victim, source) }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}
on(LogoutEvent::class) { Tomb.dismiss(plr) }

groundItem2(4838) { plr.sendMessage("Sithik is watching his tea too closely for me to take it.") }
useItem(4836).onGroundItem(4838, InteractionPolicy.GROUND_ITEM_PICKUP_BIF) {
    if (groundItem.isGlobal && groundItem.position == Position(2593, 3103, 1)) Investigation.dose(plr)
}

on(LoginEvent::class) { Investigation.openPassage(plr) }
for (id in listOf(6878, 6879, 6881, 6882)) {
    object1(id) {
        if (gameObject.position.x != 2456 || gameObject.position.y !in 3048..3049) return@object1
        val x = if (plr.x < 2456) 2457 else 2455
        plr.move(Position(x, gameObject.position.y))
    }
}

for (id in listOf(2058, 2060)) {
    combat(id) {
        attack {
            val target = other as? Player
            if (target != null && StatusEffectType.DISEASED !in target.status) {
                target.status.add(DiseaseStatusEffect(target, if (id == 2060) 25 else 10))
            }
            default()
        }
        if (id == 2060) defend {
            val player = other as? Player ?: return@defend
            if (player.equipment[Equipment.WEAPON]?.id != 4827) {
                damage = damage?.let { it.cappedAt(it.rawAmount / 4) }
            }
        }
    }
}
