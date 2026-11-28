package game.content.murderMystery

import api.predef.*
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { MurderMystery.refresh(plr) }
button(MurderMystery.JOURNAL) { MurderMystery.journal(plr) }
npc1(MurderMystery.GUARD) { MurderDialogue.guard(plr) }
npc1(MurderMystery.SALESMAN) { MurderDialogue.salesman(plr) }
for (suspect in Sinclair.entries) {
    npc1(suspect.npcId) { MurderDialogue.suspect(plr, suspect) }
    object2(suspect.clue) { MurderEvidence.inspectClaim(plr, suspect) }
    object2(suspect.barrel) { MurderEvidence.searchBarrel(plr, suspect) }
    useItem(MurderEvidence.FLOUR).onItem(suspect.possession) { MurderEvidence.dust(plr, suspect.possession) }
    useItem(MurderEvidence.FLYPAPER).onItem(suspect.dusted) {
        MurderEvidence.liftPrint(plr, suspect.dusted, suspect.print)
    }
    useItem(MurderEvidence.UNKNOWN_PRINT).onItem(suspect.print) { MurderEvidence.compare(plr, suspect) }
}
for (witness in 806..811) {
    npc1(witness) { MurderDialogue.witness(plr, witness) }
}
npc1(813) { MurderDialogue.gossip(plr) }

object2(MurderEvidence.WINDOW) { MurderEvidence.searchWindow(plr) }
object2(MurderEvidence.SACKS) { MurderEvidence.searchSacks(plr) }
object2(MurderEvidence.FLOUR_BARREL) { MurderEvidence.fillPot(plr) }
useItem(MurderEvidence.EMPTY_POT).onObject(MurderEvidence.FLOUR_BARREL) { MurderEvidence.fillPot(plr) }
useItem(MurderEvidence.POISON_POT).onObject(MurderEvidence.FLOUR_BARREL) {
    plr.sendMessage("You shouldn't use evidence from the crime scene to keep flour in.")
}
object1(MurderEvidence.DOG_GATE_EAST) { MurderEvidence.investigateDog(plr) }
object1(MurderEvidence.DOG_GATE_WEST) { MurderEvidence.investigateDog(plr) }

useItem(MurderEvidence.FLOUR).onItem(MurderEvidence.DAGGER) { MurderEvidence.dust(plr, MurderEvidence.DAGGER) }
useItem(MurderEvidence.FLYPAPER).onItem(MurderEvidence.DUSTED_DAGGER) {
    MurderEvidence.liftPrint(plr, MurderEvidence.DUSTED_DAGGER, MurderEvidence.UNKNOWN_PRINT)
}
