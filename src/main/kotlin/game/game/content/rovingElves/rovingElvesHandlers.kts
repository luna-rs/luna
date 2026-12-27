package game.content.rovingElves

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.rovingElves.RovingElves as Quest
import game.content.waterfallQuest.WaterfallQuest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
object1(5252) {
    plr.newDialogue().text("A little heat still rises from the ashes.", "The elves can't have gone far.").open()
}

DeathHookHandler.addNpcHook(Quest.GUARDIAN) {
    death { (source as? Player)?.let { Quest.dropSeed(victim, it) } }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}

item1(Quest.ENCHANTED) { Quest.plant(plr, index) }
useItem(Quest.ENCHANTED).onObject(WaterfallQuest.CHALICE) {
    if (gameObject.position == WaterfallQuest.raisedChalice) Quest.plant(plr, usedItemIndex)
}
