package game.content.ragAndBoneMan

import api.predef.*
import game.content.ragAndBoneMan.RagAndBoneMan as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

Boiler.initialize()

on(LoginEvent::class) {
    Quest.refresh(plr)
    Boiler.resume(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }
npc1(Quest.OLD_MAN) { Quest.talk(plr) }

useItem(Boiler.VINEGAR).onItem(Boiler.POT) { Boiler.pour(plr) }
for (bone in Quest.Bone.values()) {
    useItem(bone.raw).onItem(Boiler.FILLED) { Boiler.soak(plr, bone) }
    useItem(bone.clean).onNpc(Quest.OLD_MAN) { Quest.deliver(plr) }
}

// Accept the map parent and the visible variants. The saved state decides which operation is valid.
val fuelAndPots = Boiler.logs + Boiler.TINDERBOX + Quest.Bone.values().map { it.pot }
for (id in Boiler.BASE..14009) {
    object1(id) { Boiler.remove(plr) }
    for (item in fuelAndPots) {
        useItem(item).onObject(id) { Boiler.use(plr, item) }
    }
}
