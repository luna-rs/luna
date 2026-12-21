package game.content.monksFriend

import api.predef.*
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { MonksFriend.refresh(plr) }
button(MonksFriend.JOURNAL_BUTTON) { MonksFriend.journal(plr) }
npc1(MonksFriend.OMAD) { MonksFriendDialogue.omad(plr, targetNpc) }
npc1(MonksFriend.CEDRIC) { MonksFriendDialogue.cedric(plr) }
on(PlayerTickEvent::class).filter { plr.position.isWithinDistance(MonksFriendCave.entrance, 2) }.then {
    MonksFriendCave.reveal(plr)
}
for (id in MonksFriendParty.balloons) object1(id) { MonksFriendParty.burst(plr, gameObject) }
