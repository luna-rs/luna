package game.content.gertrudesCat

import api.predef.*
import api.predef.ext.*
import game.content.gertrudesCat.GertrudesCat as Quest
import game.skill.agility.LumberYardFence
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

npc1(Quest.SHILOP) { GertrudeDialogue.child(plr, targetNpc) }

useItem(Quest.DOOGLE_LEAVES).onItem(Quest.RAW_SARDINE) {
    if (usedItemId == Quest.RAW_SARDINE) Quest.season(plr, usedItemIndex, targetItemIndex)
    else Quest.season(plr, targetItemIndex, usedItemIndex)
}

npc1(Quest.FLUFFS) { Quest.approach(plr, targetNpc, pickUp = true) }
npc3(Quest.FLUFFS) { Quest.approach(plr, targetNpc, pickUp = true) }
for (id in listOf(Quest.MILK, Quest.SEASONED_SARDINE, Quest.LOST_KITTEN,
                  Quest.RAW_SARDINE, 325, 317, 315, 321, 319, 335, 333, 331, 329)) {
    useItem(id).onNpc(Quest.FLUFFS) { Quest.offer(plr, targetNpc, usedItemIndex, usedItemId) }
}

npc1(Quest.CRATE) { Quest.search(plr, targetNpc) }
object1(Quest.EMPTY_BARREL) {
    plr.sendMessage("You search the barrel and find nothing.")
}
object1(LumberYardFence.ID) {
    LumberYardFence.action(plr, gameObject)?.let { plr.submitAction(it) }
}

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.QUEST_BUTTON) { Quest.journal(plr) }
