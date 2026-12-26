package game.obj.doors

import api.predef.*
import game.content.biohazard.Biohazard
import game.content.biohazard.BiohazardScenes
import game.content.druidicRitual.CauldronArmour
import game.content.fremennikTrials.PeerPuzzle
import game.content.monkeyMadness.MmNarnode
import game.content.natureSpirit.NatureSpirit
import game.content.plagueCity.PlagueCity
import game.content.templeOfIkov.IkovDungeon
import game.content.waterfallQuest.WaterfallQuest
import game.content.witchsHouse.WitchsHouse

for (id in QuestDoors.doors.keys) {
    if (id == WaterfallQuest.PUZZLE_DOOR || id in PlagueCity.plagueDoorIds ||
        id == PlagueCity.REHNISON_DOOR || id == PlagueCity.CELL_DOOR || id == WitchsHouse.FRONT_DOOR ||
        id == WitchsHouse.EAST_GATE || id == WitchsHouse.WEST_GATE || id == WitchsHouse.SHED_DOOR) continue
    object1(id) {
        if (id == 6451 || id == 6452) {
            game.content.desertTreasure.Trials.gate(plr, gameObject)
            return@object1
        }
        if (id in QuestDoors.cauldronDoors) CauldronArmour.rattle(plr, gameObject)
        if (id in Biohazard.crateGateIds) BiohazardScenes.crossCrateGate(plr, gameObject)
        else if (id in Biohazard.varrockGateIds) BiohazardScenes.crossVarrockGate(plr, gameObject)
        else if (id == Biohazard.GUIDOR_DOOR) BiohazardScenes.crossGuidorDoor(plr, gameObject)
        else if (id == PeerPuzzle.FRONT_DOOR || id == PeerPuzzle.BACK_DOOR) PeerPuzzle.cross(plr, gameObject)
        else if (id in QuestDoors.shipyardGateIds) MmNarnode.crossShipyardGate(plr, gameObject)
        else if (id == IkovDungeon.WARRIOR_DOOR) IkovDungeon.crossWarriorDoor(plr, gameObject)
        else if (id in NatureSpirit.swampGates) {
            val enteringSwamp = Doors.isEntering(gameObject.position, gameObject.direction, plr.position)
            QuestDoors.cross(plr, gameObject) {
                if (enteringSwamp) NatureSpirit.enteredSwamp(plr)
            }
        } else QuestDoors.cross(plr, gameObject)
    }
}

for (id in LockedDoors.messages.keys) {
    object1(id) { LockedDoors.tryOpen(plr, gameObject.id) }
}
