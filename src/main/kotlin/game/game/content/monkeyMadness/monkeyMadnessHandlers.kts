package game.content.monkeyMadness

import api.combat.death.DeathHookHandler
import api.combat.npc.NpcCombatHandler.combat
import api.combat.player.PlayerCombatHandler.playerStopAttack
import api.predef.*
import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.EquipmentChangeEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.event.impl.ItemClickEvent.ItemFifthClickEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Mm.refresh(plr) }
button(Mm.JOURNAL_WIDGET) { MmJournal.open(plr) }

npc1(Mm.CARANOCK) { MmNarnode.caranock(plr, targetNpc) }

object1(HangarPuzzle.PANEL) { HangarPuzzle.panel(plr) }
object1(HangarPuzzle.CRATE) { HangarPuzzle.crate(plr) }
item1(Mm.SPARE_CONTROLS) { HangarPuzzle.view(plr) }
on(ItemFifthClickEvent::class).filter { interfaceId == HangarPuzzle.GRID }.then { HangarPuzzle.move(plr, index, id) }

object1(ApeAtoll.JAIL_DOOR) { ApeAtoll.pickLock(plr, gameObject) }
object1(ApeAtoll.GNOME_CELL_DOOR) { ApeAtoll.pickLock(plr, gameObject) }

// The ninja guards knock a human out rather than cut them down.
combat(*Mm.NINJA_CAPTAINS.toIntArray()) {
    attack { if (ApeAtoll.strike(npc, other, true)) melee(launch = { null }) else default() }
}
combat(Mm.NINJA_GUARD) {
    attack { if (ApeAtoll.strike(npc, other, false)) melee(launch = { null }) else default() }
}

// Conversations across the jail, palace and zoo barriers use a short line of sight.
val throughBars = InteractionPolicy(InteractionType.LINE_OF_SIGHT, 5)

npc1(Mm.LUMO, { _, _ -> throughBars }) { MmSquad.lumo(plr) }
npc1(Mm.BUNKDO, { _, _ -> throughBars }) { MmSquad.bunkdo(plr) }
npc1(Mm.CARADO, { _, _ -> throughBars }) { MmSquad.carado(plr) }
npc1(Mm.TREFAJI) { MmSquad.jailGuard(plr, targetNpc) }
npc1(Mm.ABERAB) { MmSquad.jailGuard(plr, targetNpc) }
npc1(Mm.KARAM) { MmSquad.karam(plr) }
npc1(Mm.KARAM_HIDDEN) { plr.talk { text("He seems too busy to talk.") } }
npc1(Mm.GARKOR) { MmSquad.garkor(plr) }
npc1(Mm.ZOOKNOCK) { MmSquad.zooknock(plr) }
npc1(Mm.BUNKWICKET) { MmSquad.sapper(plr, targetNpc) }
npc1(Mm.WAYMOTTIN) { MmSquad.sapper(plr, targetNpc) }
for (item in listOf(Mm.DENTURES, Mm.GOLD_BAR, Mm.AMULET_MOULD, Mm.TALISMAN) + Mm.REMAINS.keys + Mm.GREEGREES) {
    useItem(item).onNpc(Mm.ZOOKNOCK) { MmSquad.give(plr, usedItemIndex, usedItemId) }
}

for (id in MmVillage.CRATES.keys) {
    object1(id) { MmVillage.crate(plr, id) }
}
object1(MmVillage.HOLE_CRATE) { MmVillage.holeCrate(plr) }
for (wall in MmVillage.FLAME_WALLS) {
    useItem(Mm.ENCHANTED_BAR).onObject(wall) { MmVillage.smithBar(plr, usedItemIndex) }
}
useItem(Mm.ENCHANTED_BAR).onObject(MmVillage.PYRE) { MmVillage.heatBar(plr) }
useItem(Mm.BALL_OF_WOOL).onItem(Mm.UNSTRUNG_AMULET) { MmVillage.stringAmulet(plr) }
for (tree in MmVillage.BANANA_TREES) {
    object1(tree) { MmVillage.bananaTree(plr, gameObject) }
}
object1(MmVillage.PINEAPPLE) { MmVillage.pineapple(plr, gameObject) }
object1(MmVillage.BRIDGE_END) { MmVillage.jumpOffBridge(plr) }
object2(MmVillage.BOOKCASE) { plr.sendMessage("You find nothing to suit your reading taste here.") }

npc1(Mm.MONKEY_CHILD) { MmVillage.child(plr) }
useItem(Mm.BANANA).onNpc(Mm.MONKEY_CHILD) { MmVillage.offerChild(plr, usedItemIndex, usedItemId) }
useItem(Mm.TALISMAN).onNpc(Mm.MONKEY_CHILD) { MmVillage.offerChild(plr, usedItemIndex, usedItemId) }
npc1(Mm.MONKEYS_AUNT) { MmVillage.aunt(plr) }
npc1(Mm.MONKEYS_UNCLE) { MmVillage.uncle(plr) }
npc1(Mm.DUGOPUL) { MmVillage.dugopul(plr) }
for (id in listOf(Mm.HAFUBA, Mm.DENADU, Mm.LOFU)) {
    npc1(id) { MmVillage.priest(plr, targetNpc) }
}
npc1(Mm.PADULAH) { MmVillage.padulah(plr) }
npc1(Mm.SLEEPING_MONKEY) { plr.talk { text("The monkey looks a little too sleepy to talk to.") } }

npc1(Mm.ELDER_GUARD_WEST) { MmPalace.elderGuardWest(plr) }
npc1(Mm.ELDER_GUARD_EAST, { _, _ -> throughBars }) { MmPalace.elderGuardEast(plr, targetNpc) }
npc1(Mm.KRUK) { MmPalace.kruk(plr) }
npc1(Mm.UWOGO) { MmPalace.adviser(plr, targetNpc) }
npc1(Mm.MURUWOI) { MmPalace.adviser(plr, targetNpc) }
object1(MmPalace.THRONE) { MmPalace.throne(plr, gameObject) }
useItem(Mm.BACKPACK_MONKEY).onObject(MmPalace.THRONE) { MmPalace.showMonkey(plr, gameObject) }
npc1(Mm.MONKEY_MINDER, { _, _ -> throughBars }) { MmPalace.minder(plr, targetNpc) }
npc1(Mm.ZOO_MONKEY) { MmPalace.zooMonkey(plr, targetNpc) }
npc1(Mm.FREED_MONKEY) { MmPalace.zooMonkey(plr, targetNpc) }
item1(Mm.BACKPACK_MONKEY) { MmPalace.poke(plr) }
for (food in listOf(Mm.BANANA, 4012, 4014, 4016)) {
    useItem(food).onItem(Mm.BACKPACK_MONKEY) {
        val slot = if (usedItemId == food) usedItemIndex else targetItemIndex
        MmPalace.feed(plr, slot, food)
    }
}
on(LoginEvent::class) {
    MmPalace.chatter(plr)
    MmBattle.resume(plr)
}

on(EquipmentChangeEvent::class) {
    if (index == Equipment.AMULET && newItem?.id == Mm.SIGIL) MmBattle.wearSigil(plr)
}
npc1(Mm.GARKOR_BATTLE) { MmBattle.garkor(plr) }
npc1(Mm.ZOOKNOCK_BATTLE) { MmBattle.zooknock(plr) }
npc1(Mm.BONZARA) { MmBattle.bonzara(plr) }
combat(Mm.JUNGLE_DEMON) {
    attack { MmBattle.demonAttack(npc, other) { default() } }
    defend { if (!MmBattle.mayAttack(other, npc)) damage = damage?.cappedAt(0) }
}
playerStopAttack { attack ->
    val target = attack.victim
    if (target is Npc && !MmBattle.mayAttack(this, target)) {
        sendMessage("That is not your enemy!")
        true
    } else false
}
DeathHookHandler.addNpcHook(Mm.JUNGLE_DEMON) {
    death { MmBattle.demonDied(victim, source) }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}

object1(ApeAtollCaves.SPRING_ROCK) { ApeAtollCaves.inspectSpringRock(plr) }
useItem(ApeAtollCaves.PLANK).onObject(ApeAtollCaves.SPRING_ROCK) { ApeAtollCaves.layPlank(plr, gameObject, usedItemIndex) }
