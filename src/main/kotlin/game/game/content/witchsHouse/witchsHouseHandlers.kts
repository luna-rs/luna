package game.content.witchsHouse

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.witchsHouse.WitchsHouse as Quest
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
npc1(Quest.BOY) { WitchsHouseDialogue.talk(plr, targetNpc) }

object1(Quest.POT) {
    Quest.offerProp(plr, Quest.FRONT_KEY, "You find a key under the flowerpot.", "You find nothing under the flowerpot.")
}
object1(Quest.FRONT_DOOR) { Quest.crossFront(plr, gameObject) }
useItem(Quest.FRONT_KEY).onObject(Quest.FRONT_DOOR) { Quest.crossFront(plr, gameObject) }
for (gate in listOf(Quest.EAST_GATE, Quest.WEST_GATE)) {
    object1(gate) { Quest.crossGate(plr, gameObject) }
}

object1(Quest.CUPBOARD) { Entrances.replace(gameObject, Quest.OPEN_CUPBOARD, 500) }
object1(Quest.OPEN_CUPBOARD) { Quest.searchCupboard(plr) }
object2(Quest.OPEN_CUPBOARD) { Entrances.replace(gameObject, Quest.CUPBOARD) }
useItem(Quest.CHEESE).onObject(Quest.MOUSE_HOLE) {
    if (!WitchsGarden.lureMouse(plr, usedItemIndex)) plr.sendMessage("Nothing seems interested in the cheese.")
}
useItem(Quest.MAGNET).onNpc(Quest.MOUSE) { WitchsGarden.attachMagnet(plr, targetNpc, usedItemIndex) }
item1(Quest.DIARY) { Quest.readDiary(plr) }

object2(Quest.FOUNTAIN) {
    Quest.offerProp(plr, Quest.SHED_KEY, "You find a small key in the fountain's hidden compartment.",
        "There is nothing else in the fountain.")
}
object1(Quest.SHED_DOOR) { Quest.crossShed(plr, gameObject) }
useItem(Quest.SHED_KEY).onObject(Quest.SHED_DOOR) { Quest.crossShed(plr, gameObject) }

for (id in WitchsExperiment.ids) {
    DeathHookHandler.addNpcHook(id) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
        death { WitchsExperiment.defeated(victim, source) }
    }
}
on(LogoutEvent::class) {
    WitchsExperiment.clear(plr)
    WitchsGarden.clearMouse(plr)
}
on(ServerLaunchEvent::class) { WitchsGarden.startPatrol(world) }
