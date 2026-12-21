package game.content.myreque

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.myreque.MyrequeQuest as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
on(PlayerTickEvent::class) { MyrequeScene.update(plr) }
on(LogoutEvent::class) { MyrequeScene.remove(plr) }

button(Quest.JOURNAL) { Quest.journal(plr) }

for (id in listOf(Quest.VANSTROM, Quest.STRANGER)) {
    npc1(id) { MyrequeDialogue.tavern(plr, targetNpc) }
}
npc1(Quest.CYREG) { MyrequeDialogue.cyreg(plr) }
npc1(Quest.CURPILE) { MyrequeDialogue.curpile(plr) }
npc1(Quest.VELIAF) { MyrequeDialogue.veliaf(plr) }
for (id in Quest.members.keys) {
    npc1(id) { MyrequeDialogue.member(plr, targetNpc) }
}

DeathHookHandler.addNpcHook(Quest.HELLHOUND) {
    val npc = victim
    if (npc !is MyrequeScene.SceneNpc) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
    } else {
        preDeath { npc.animation(Animation(npc.combatDef().deathAnimation)) }
        death { MyrequeScene.defeated(npc, source) }
    }
}
