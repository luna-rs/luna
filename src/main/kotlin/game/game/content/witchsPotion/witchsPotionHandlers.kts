package game.content.witchsPotion

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.witchsPotion.WitchsPotion as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
npc1(Quest.HETTY) { HettyDialogue.talk(plr) }
object1(Quest.CAULDRON) {
    if (gameObject.position == Quest.cauldron) Quest.drink(plr)
}

for (id in Quest.rats) {
    DeathHookHandler.addNpcHook(id) {
        death { (source as? Player)?.let { Quest.dropTail(victim, it) } }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}
