package game.content.natureSpirit

import api.predef.*
import game.content.mortMyre.MortMyre
import game.content.natureSpirit.NatureSpirit as Quest
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
on(PlayerTickEvent::class).filter { Quest.stage(plr) != Quest.UNSTARTED }.then { NatureSpiritScene.update(plr) }
on(LogoutEvent::class) { NatureSpiritScene.remove(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

for (actor in listOf(Quest.FILLIMAN, Quest.SPIRIT)) {
    npc1(actor) { NatureSpiritDialogue.filliman(plr, targetNpc) }
}
npc1(Quest.ULIZIUS) {
    plr.newDialogue().npc(Quest.ULIZIUS, "Mind the ghasts if you go through that gate. They'll spoil the food in your pack if they catch you.").open()
}

useItem(Quest.MIRROR).onNpc(Quest.FILLIMAN) { NatureSpiritDialogue.showMirror(plr, targetNpc, usedItemIndex) }
useItem(Quest.JOURNAL).onNpc(Quest.FILLIMAN) { NatureSpiritDialogue.returnJournal(plr, targetNpc, usedItemIndex) }
item1(Quest.JOURNAL) {
    Entrances.itemBox(plr, Quest.JOURNAL, "The ritual needs something from nature, something with faith, and something freely given by the spirit-to-be.")
}
item1(Quest.SCROLL) { MortMyre.castScroll(plr, index) }

useItem(MortMyre.FUNGUS).onObject(Quest.NATURE_STONE) {
    if (Quest.stage(plr) < Quest.PICKED_FUNGUS) plr.sendMessage("The fungus needs to be freshly picked.")
    else Quest.offer(plr, usedItemIndex, usedItemId, Quest.NATURE_OFFERED)
}
for (scroll in listOf(Quest.SCROLL, Quest.USED_SCROLL)) {
    useItem(scroll).onObject(Quest.SPIRIT_STONE) { Quest.offer(plr, usedItemIndex, usedItemId, Quest.SPIRIT_OFFERED) }
}
object5(Quest.NATURE_STONE) { plr.sendMessage("A symbol of nature is scratched into the stone.") }
object5(Quest.FAITH_STONE) { plr.sendMessage("A symbol of faith is scratched into the stone.") }
object5(Quest.SPIRIT_STONE) { plr.sendMessage("The stone bears the symbol of a spirit.") }