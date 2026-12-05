
package game.content.biohazard

import game.content.biohazard.Biohazard as Quest
import game.content.biohazard.Biohazard.admittedAsDoctor
import game.content.biohazard.Biohazard.admittedAsPriest
import game.content.biohazard.Biohazard.openedCrateGate
import game.content.biohazard.Biohazard.searchedByGuard
import game.obj.doors.Doors
import game.obj.doors.QuestDoors
import game.skill.agility.AgilityAction
import game.skill.agility.AgilityApproach
import game.skill.agility.AgilityStep
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject

/**
 * Object interactions and story checks alongside ordinary passage.
 *
 * @author lare96
 */
object BiohazardScenes {
    fun climbWall(player: Player, westbound: Boolean) {
        val start = if (westbound) Quest.eastWall else Quest.westWall
        val end = if (westbound) Quest.westWall else Quest.eastWall
        val stages = if (westbound) Quest.RELEASED_PIGEONS..Quest.FOUND_DISTILLATOR
                     else Quest.CROSSED_WALL..Quest.COMPLETE
        val onCorrectSide = if (westbound) player.x >= start.x else player.x <= start.x
        if (!player.position.isWithinDistance(start, 8) || !onCorrectSide || player.isLocked) return
        val climb = {
            val action = AgilityAction(player, listOf(AgilityStep(end, 4, animation = 819)), null,
                start = { player.sendMessage("You climb up the rope ladder...") },
                valid = { player.isAlive && player.position == start && Quest.stage(player) in stages })
            action.onSuccess = {
                player.sendMessage("...and drop down on the other side.")
                if (westbound) Quest.advance(player, Quest.RELEASED_PIGEONS, Quest.CROSSED_WALL)
            }
            player.submitAction(action)
        }
        if (player.position == start) climb() else player.submitAction(AgilityApproach(player, start) { climb() })
    }

    fun releasePigeons(player: Player, slot: Int) {
        val pos = player.position
        if (Quest.stage(player) != Quest.FED_TOWER || pos.z != 0 || pos.x !in 2559..2565 || pos.y !in 3299..3307) {
            player.sendMessage("The pigeons don't want to leave the cage.")
            return
        }
        if (player.inventory.remove(slot, Item(Quest.PIGEONS))) {
            player.inventory.add(Item(Quest.EMPTY_CAGE))
            Quest.advance(player, Quest.FED_TOWER, Quest.RELEASED_PIGEONS)
            player.sendMessage("The pigeons fly towards the watchtower. The mourners try to scare them away.")
        }
    }

    fun squeezeFence(player: Player, fence: GameObject) {
        if (fence.position != Quest.fence || player.isLocked || !player.isAlive) return
        val farSide = fence.position.translate(1, 0)
        val destination = if (player.x <= fence.position.x) farSide else fence.position
        player.submitAction(AgilityAction(player, listOf(AgilityStep(destination, 2, animation = 819)), null))
    }

    fun enterHeadquarters(player: Player, entering: Boolean) {
        if (!entering || Quest.stage(player) != Quest.SPOILED_STEW) return
        if (Quest.wearingDoctorGown(player)) {
            player.admittedAsDoctor = true
            player.sendMessage("The guard takes you for the doctor and asks you to see the sick mourner upstairs.")
        } else player.sendMessage("The guard is waiting for a doctor to see the sick mourner upstairs.")
    }

    fun crossCrateGate(player: Player, gate: GameObject) {
        QuestDoors.cross(player, gate) {
            if (Quest.stage(player) == Quest.SPOILED_STEW && player.x == 2551 && player.admittedAsDoctor &&
                player.inventory.contains(Quest.MOURNER_KEY)) {
                player.openedCrateGate = true
                player.sendMessage("The mourner's key fits the gate.")
            }
        }
    }

    fun searchCrate(player: Player) {
        val stage = Quest.stage(player)
        if ((stage == Quest.FOUND_DISTILLATOR || stage == Quest.SPOILED_STEW && player.openedCrateGate) &&
            Quest.give(player, Quest.DISTILLATOR)) {
            Quest.advance(player, Quest.SPOILED_STEW, Quest.FOUND_DISTILLATOR)
            player.sendMessage("You find Elena's distillator in the crate.")
        } else player.sendMessage("You find nothing else of interest in the crate.")
    }

    fun crossVarrockGate(player: Player, gate: GameObject) {
        QuestDoors.cross(player, gate) {
            if (gate.position.x != 3264 || gate.position.y !in 3405..3406 ||
                player.x != 3263 || Quest.stage(player) !in Quest.DELIVERED_DISTILLATOR until Quest.FOUND_SECRET) return@cross
            player.searchedByGuard = true
            player.sendMessage("The guard searches your bag for suspicious vials.")
            for ((id, name) in Quest.vials) {
                if (player.inventory.remove(Item(id))) player.sendMessage("He confiscates your vial of $name.")
            }
            player.sendMessage("The guard waves you through.")
        }
    }

    fun crossGuidorDoor(player: Player, door: GameObject) {
        QuestDoors.cross(player, door) {
            if (door.position == Quest.guidorDoor && Doors.isEntering(door.position, door.direction, player.position) &&
                Quest.stage(player) == Quest.SPOKE_TO_CHEMIST) {
                if (Quest.wearingPriestRobes(player)) {
                    player.admittedAsPriest = true
                    player.sendMessage("Guidor's wife asks you to see her husband.")
                } else player.sendMessage("Guidor's wife says she is only expecting a priest.")
            }
        }
    }
}
