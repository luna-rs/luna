package game.content.fishingContest

import api.predef.*
import game.content.fishingContest.FishingContest as Quest
import game.content.fishingContest.HemensterContest as Contest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) {
    Quest.refresh(plr)
    Contest.updateStranger(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

for (dwarf in Quest.dwarves.keys) {
    npc1(dwarf) { FishingContestDialogue.dwarf(plr, dwarf) }
}

npc1(Contest.BONZO) { Contest.talk(plr) }
npc3(Contest.BONZO) { Contest.pay(plr) }
npc1(Contest.MORRIS) {
    plr.sendMessage("Morris watches the competitors come and go.")
}
npc1(Contest.GRANDPA_JACK) {
    plr.newDialogue().npc(Contest.GRANDPA_JACK, "I won that contest four years straight!",
        "The biggest fish are by the outflow pipes. They're partial to red vine worms.",
        "Dig around the vines in McGrubor's Wood to find some.").open()
}
npc1(Contest.STRANGER) {
    val head = Contest.strangerHead(plr)
    plr.newDialogue().npc(head, "I come from far avay, vere the sun iz not so bright.",
        "I can't stand the smell of garlic, either.").open()
}
npc1(Contest.BIG_DAVE) { plr.newDialogue().npc(Contest.BIG_DAVE, "Oi! I'm fishing here.").open() }
npc1(Contest.JOSHUA) { plr.newDialogue().npc(Contest.JOSHUA, "This is my fishing spot.").open() }

for (spot in Contest.WILLOW_SPOT..Contest.JOSHUA_SPOT) {
    npc1(spot, false) { Contest.fish(plr, targetNpc) }
}
for (vine in Contest.vines) {
    object1(vine) { Contest.dig(plr) }
    useItem(Contest.SPADE).onObject(vine) { Contest.dig(plr) }
}
object1(Contest.PIPE, { _, _ -> Contest.pipeReach }) {
    plr.sendMessage("You search the pipe and find nothing of interest.")
}
useItem(Contest.GARLIC).onObject(Contest.PIPE, { _, _ -> Contest.pipeReach }) {
    Contest.stashGarlic(plr, usedItemIndex)
}