package game.content.questRewards

import api.predef.*
import game.content.familyCrest.FitzharmonDialogue
import game.content.questRewards.FamilyCrest.Son

npc1(FamilyCrest.DIMINTHEIS) { FitzharmonDialogue.dimintheis(plr, targetNpc) }

for (son in Son.values()) {
    npc1(son.npc) { FitzharmonDialogue.son(plr, targetNpc, son) }
}
