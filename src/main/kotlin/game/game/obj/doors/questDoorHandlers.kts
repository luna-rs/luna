package game.obj.doors

import api.predef.*
import game.content.druidicRitual.CauldronArmour
import game.content.fremennikTrials.PeerPuzzle
import game.content.plagueCity.PlagueCity
import game.content.waterfallQuest.WaterfallQuest

for (id in QuestDoors.doors.keys) {
    if (id == WaterfallQuest.PUZZLE_DOOR || id in PlagueCity.plagueDoorIds ||
        id == PlagueCity.REHNISON_DOOR || id == PlagueCity.CELL_DOOR) continue
    object1(id) {
        if (id in QuestDoors.cauldronDoors) CauldronArmour.rattle(plr, gameObject)
        if (id == PeerPuzzle.FRONT_DOOR || id == PeerPuzzle.BACK_DOOR) PeerPuzzle.cross(plr, gameObject)
        else QuestDoors.cross(plr, gameObject)
    }
}

for (id in LockedDoors.messages.keys) {
    object1(id) { LockedDoors.tryOpen(plr, gameObject.id) }
}
