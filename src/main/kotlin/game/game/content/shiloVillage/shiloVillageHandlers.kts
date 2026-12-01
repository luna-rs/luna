package game.content.shiloVillage

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.junglePotion.JunglePotion
import game.skill.mining.Pickaxe
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.RegionChangedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import game.content.shiloVillage.ShiloVillage as Quest
import game.content.shiloVillage.ShiloTombs as Tombs

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }
npc1(Quest.MOSOL) { ShiloDialogue.mosol(plr) }
for (id in ShiloDialogue.evidence) {
    useItem(id).onNpc(JunglePotion.TRUFITUS) { ShiloDialogue.show(plr, id) }
}

for (id in 2217..2219) {
    object1(id) { AhZaRhoon.inspectMound(plr, search = false) }
    object2(id) { AhZaRhoon.inspectMound(plr, search = true) }
    for (supply in Quest.lights + Quest.SPADE + Quest.ROPE) {
        useItem(supply).onObject(id) { AhZaRhoon.useMound(plr, supply, usedItemIndex) }
    }
}

object2(2220) { AhZaRhoon.rubble(plr, gameObject.position) }
object1(2221) { plr.newDialogue().text("The stone has unusual markings.").open() }
object2(2221) { plr.newDialogue().text("A removable stone plaque is set into the rock.").open() }
useItem(Quest.CHISEL).onObject(2221) { AhZaRhoon.plaque(plr, Quest.CHISEL, 9) }
useItem(Quest.SPADE).onObject(2221) { AhZaRhoon.plaque(plr, Quest.SPADE, 29) }
for (pickaxe in Pickaxe.entries) {
    useItem(pickaxe.id).onObject(2221) { AhZaRhoon.plaque(plr, pickaxe.id, 19) }
}
object2(2222) { AhZaRhoon.searchBookcase(plr) }
object2(2223) {
    if (!Quest.complete(plr)) Quest.find(plr, Quest.CRUMPLED, "You find an ornate scroll in the sacks.")
}
object1(2224) { plr.newDialogue().text("An old skeleton hangs from the gallows.").open() }
object2(2224) { AhZaRhoon.searchGallows(plr) }
object1(2225) { plr.newDialogue().text("Beyond the waterfall is a treacherous path to the surface.").open() }
object2(2225) { AhZaRhoon.waterfall(plr, gameObject.position) }
object1(2226) { plr.newDialogue().text("The table is badly damaged, but the wood might be useful.").open() }
object2(2226) { AhZaRhoon.raft(plr) }

item1(Quest.PLAQUE) {
    val message = if (Quest.hasClue(plr, Quest.Clue.PLAQUE)) "Here lies the traitor Zadimus. Let his spirit be tormented."
                  else "You cannot make out the writing. Trufitus may be able to translate it."
    plr.newDialogue().text(message).open()
}
item1(Quest.TATTERED) { AhZaRhoon.readScroll(plr, tattered = true) }
item1(Quest.CRUMPLED) { AhZaRhoon.readScroll(plr, tattered = false) }
item1(Quest.ZADIMUS_REMAINS) { ShiloArtifacts.buryZadimus(plr) }
item1(Quest.SHARD) { plr.newDialogue().text("You remember Zadimus's words: I am the key, but only kin may approach her.").open() }
item1(Quest.NOTES) {
    plr.newDialogue().text("Rashiliyia's tomb lies north of Ah Za Rhoon.",
        "A crystal charged with spiritual energy will show how close you are.").open()
}
item1(Quest.CRYSTAL) { ShiloArtifacts.crystal(plr) }
useItem(Quest.CHISEL).onItem(Quest.POMMEL) { ShiloArtifacts.carve(plr, Quest.POMMEL, Quest.CHISEL, Quest.IVORY, 15, 4.0) }
useItem(Quest.IVORY).onItem(Quest.BRONZE_WIRE) {
    ShiloArtifacts.carve(plr, Quest.IVORY, Quest.BRONZE_WIRE, Quest.BEADS, 16, 3.0)
}
useItem(Quest.SHARD).onItem(Quest.CHISEL) { ShiloArtifacts.carve(plr, Quest.SHARD, Quest.CHISEL, Quest.KEY, 20, 3.0) }

object1(Tombs.BROKEN_CART) { Tombs.brokenCart(plr, gameObject, search = false) }
object2(Tombs.BROKEN_CART) { Tombs.brokenCart(plr, gameObject, search = true) }
object1(Tombs.CAIRN_ROCKS) { Tombs.climbCairn(plr, gameObject) }
object1(Tombs.BERVIRIUS_DOLMEN) { plr.newDialogue().text("Two crossed palm trees are carved into the dolmen.").open() }
object2(Tombs.BERVIRIUS_DOLMEN) { Tombs.searchBervirius(plr) }
useItem(Quest.REMAINS).onObject(Tombs.BERVIRIUS_DOLMEN) { ShiloArtifacts.layToRest(plr) }
object2(Tombs.PALM) { Tombs.revealDoor(plr) }

for (id in Tombs.hillsideDoors) {
    object1(id) { Tombs.enterRashiliyia(plr, withKey = false) }
    object2(id) { Tombs.inspectDoor(plr) }
    useItem(Quest.KEY).onObject(id) { Tombs.enterRashiliyia(plr, withKey = true) }
}
for (id in Tombs.tombExitDoors) {
    object1(id) { Tombs.exitRashiliyia(plr) }
    object2(id) { plr.newDialogue().text("A small bone lock is set into the door.").open() }
    useItem(Quest.KEY).onObject(id) { Tombs.exitRashiliyia(plr) }
}
for (id in Tombs.ancientGates) {
    object1(id) { Tombs.ancientGate(plr) }
    object2(id) { plr.newDialogue().text("A figure wearing a necklace is engraved on the gate.").open() }
}
object1(Tombs.TOMB_ROCKS) { Tombs.climbTombRocks(plr) }
for (id in Tombs.skeletalDoors) {
    object2(id) { plr.newDialogue().text("Three recesses are set into the skeletal carving.").open() }
    useItem(Quest.BONES).onObject(id) { Tombs.offerBone(plr, gameObject, usedItemIndex) }
}
object1(Tombs.RASH_DOLMEN) { Nazastarool.search(plr, gameObject.position) }
object2(Tombs.RASH_DOLMEN) { Nazastarool.search(plr, gameObject.position) }

for (id in Nazastarool.ids) {
    DeathHookHandler.addNpcHook(id) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
        death { Nazastarool.defeated(victim, source) }
    }
}
on(RegionChangedEvent::class) {
    if (oldRegion.id in AhZaRhoon.regions && newRegion.id !in AhZaRhoon.regions &&
        Quest.stage(plr) == Quest.ENTERED_TEMPLE) Quest.advance(plr, Quest.LEFT_TEMPLE)
}
on(LogoutEvent::class) { Nazastarool.logout(plr) }
