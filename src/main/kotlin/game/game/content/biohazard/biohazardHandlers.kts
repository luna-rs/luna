
package game.content.biohazard

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.biohazard.Biohazard as Quest
import game.content.biohazard.Biohazard.admittedAsDoctor
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.item.Item
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }

npc1(Quest.JERICO) { BiohazardDialogue.jerico(plr, targetNpc) }
npc1(Quest.OMART) { BiohazardDialogue.wall(plr, targetNpc) }
npc1(Quest.KILRON) { BiohazardDialogue.wall(plr, targetNpc) }
npc1(Quest.NURSE) { BiohazardDialogue.nurse(plr, targetNpc) }
npc1(Quest.SICK_MOURNER) { BiohazardDialogue.mourner(plr, targetNpc) }
npc1(Quest.WIFE) { BiohazardDialogue.wife(plr, targetNpc) }
npc1(Quest.GUIDOR) { BiohazardDialogue.guidor(plr, targetNpc) }
npc1(Quest.LATHAS) { BiohazardDialogue.lathas(plr, targetNpc) }
npc1(Quest.GUARD) {
    plr.newDialogue().npc(Quest.GUARD, "Please move along. I'm looking for anyone carrying suspicious vials.").open()
}

for (errand in BiohazardErrand.entries) {
    npc1(errand.sender) { BiohazardDialogue.send(plr, targetNpc, errand) }
    npc1(errand.receiver) { BiohazardDialogue.receive(plr, targetNpc, errand) }
}

object1(Quest.FEED_CUPBOARD) {
    if (gameObject.position == Quest.feedCupboard) Entrances.replace(gameObject, Quest.OPEN_FEED_CUPBOARD)
}
object2(Quest.OPEN_FEED_CUPBOARD) {
    if (gameObject.position == Quest.feedCupboard) Entrances.replace(gameObject, Quest.FEED_CUPBOARD)
}
object1(Quest.OPEN_FEED_CUPBOARD) {
    if (gameObject.position == Quest.feedCupboard) {
        if (Quest.stage(plr) == Quest.SPOKE_TO_JERICO) Quest.give(plr, Quest.BIRD_FEED)
        plr.sendMessage("The cupboard is full of bird feed.")
    }
}
object1(Quest.TOWER) {
    val lookout = world.locator.findNpcs(gameObject.position, 5) { it.id == 372 }.firstOrNull()
    if (lookout != null) {
        plr.newDialogue().npc(lookout.id, "Keep away, civilian. This tower is here for your protection.").open()
    }
}
useItem(Quest.BIRD_FEED).onObject(Quest.TOWER) {
    if (Quest.stage(plr) == Quest.SPOKE_TO_JERICO && plr.inventory.remove(usedItemIndex, Item(Quest.BIRD_FEED))) {
        Quest.advance(plr, Quest.SPOKE_TO_JERICO, Quest.FED_TOWER)
        plr.sendMessage("You scatter bird feed over the watchtower.")
    }
}
item1(Quest.PIGEONS) { BiohazardScenes.releasePigeons(plr, index) }
object1(Quest.FENCE) { BiohazardScenes.squeezeFence(plr, gameObject) }
useItem(Quest.ROTTEN_APPLE).onObject(Quest.STEW) {
    if (gameObject.position == Quest.stew && Quest.stage(plr) == Quest.CROSSED_WALL &&
        plr.inventory.remove(usedItemIndex, Item(Quest.ROTTEN_APPLE))) {
        Quest.advance(plr, Quest.CROSSED_WALL, Quest.SPOILED_STEW)
        plr.sendMessage("You put the rotten apple in the stew. It dissolves into the pot.")
    }
}
object1(Quest.GOWN_CUPBOARD) {
    if (gameObject.position == Quest.gownCupboard) Entrances.replace(gameObject, Quest.OPEN_GOWN_CUPBOARD)
}
object2(Quest.OPEN_GOWN_CUPBOARD) {
    if (gameObject.position == Quest.gownCupboard) Entrances.replace(gameObject, Quest.GOWN_CUPBOARD)
}
object1(Quest.OPEN_GOWN_CUPBOARD) {
    if (gameObject.position == Quest.gownCupboard) {
        if (Quest.stage(plr) == Quest.SPOILED_STEW && Quest.give(plr, Quest.DOCTORS_GOWN)) {
            plr.sendMessage("You find a doctor's gown in the cupboard.")
        } else plr.sendMessage("You find nothing else of interest in the cupboard.")
    }
}
object1(Quest.CRATE) {
    if (gameObject.position == Quest.crate) BiohazardScenes.searchCrate(plr)
}
for (id in Quest.crateGateIds) {
    useItem(Quest.MOURNER_KEY).onObject(id) { BiohazardScenes.crossCrateGate(plr, gameObject) }
}

DeathHookHandler.addNpcHook(Quest.SICK_MOURNER) {
    death {
        val killer = source as? Player
        if (killer != null && victim.position.z == 1 && Quest.stage(killer) == Quest.SPOILED_STEW &&
            killer.admittedAsDoctor && Quest.wearingDoctorGown(killer) && Quest.give(killer, Quest.MOURNER_KEY)) {
            killer.sendMessage("You search the mourner and find a key.")
        }
    }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
