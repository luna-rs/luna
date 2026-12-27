package api.bot.webwalk.walk.crossing

import api.bot.Suspendable.waitFor
import api.bot.webwalk.plan.PlanLeg
import api.bot.webwalk.walk.LegContext
import api.predef.*
import game.content.miningGuild.MiningGuild
import game.content.priestInPeril.PriestInPeril
import game.content.fishingGuild.FishingGuild
import game.content.craftingGuild.CraftingGuild
import game.content.gnomeBall.GnomeBall
import game.content.grandTree.GrandTree
import game.content.hardwoodGrove.HardwoodGrove
import game.obj.doors.BrassKeyDoor
import game.obj.doors.Doors
import game.obj.doors.GnomeStrongholdGate
import game.obj.doors.GrandTreeDoors
import game.obj.doors.JewellersDoor
import game.obj.doors.QuestDoors
import game.obj.doors.TaverleyJailDoor
import game.obj.doors.TrollArenaGates
import game.obj.doors.TenzingDoors
import game.skill.thieving.lockedDoor.ChaosDruidTowerDoorAction
import game.skill.thieving.lockedDoor.YanilleDoorAction
import kotlin.time.Duration.Companion.seconds

/**
 * Crosses skill-gated and scripted doors through their normal click handlers, retrying failed lockpicks.
 *
 * @author lare96
 */
object ConditionalDoorCrossing : CrossingHandler {

    const val ID = "conditional_door"

    override suspend fun cross(context: LegContext, leg: PlanLeg): String? {
        val action = leg.action ?: return "the leg has no object"
        val id = action.objectId ?: return "the leg has no object id"
        val position = action.objectPosition ?: return "the leg has no object position"
        val hardwood = id == 9038 || id == 9039
        val treeDoor = GrandTreeDoors.Leaf.entries.firstOrNull { it.closed == id }
        if (id != YanilleDoorAction.DOOR && id != ChaosDruidTowerDoorAction.DOOR && id != MiningGuild.DOOR &&
            id != CraftingGuild.DOOR && id != JewellersDoor.DOOR && id != BrassKeyDoor.DOOR &&
            id != TaverleyJailDoor.DUSTY_KEY_GATE.closed && id != GnomeBall.GATE &&
            id != GnomeStrongholdGate.GATE && id != FishingGuild.DOOR && !hardwood &&
            TrollArenaGates.GATES.none { it.id == id } && id !in TenzingDoors.IDS &&
            id !in 79..82 && id !in QuestDoors.fortressDoors && id !in QuestDoors.cauldronDoors && id !in QuestDoors.hemensterGates &&
            id !in QuestDoors.heroesDoors && id !in QuestDoors.workshopWalls && id !in QuestDoors.legendsDoors &&
            id !in QuestDoors.shipyardGateIds && QuestDoors.ikovPassages[id] != position &&
            id != GrandTree.ROOT_DOOR && treeDoor == null && id != PriestInPeril.CELL && id !in PriestInPeril.TEMPLE_DOORS &&
            id != QuestDoors.MISCELLANIA_THRONE_DOOR) {
            return "unsupported conditional door $id"
        }
        if (treeDoor != null && (position != treeDoor.position ||
                !(leg.from == treeDoor.south && leg.to == treeDoor.north ||
                    leg.from == treeDoor.north && leg.to == treeDoor.south))) {
            return "unsupported Grand Tree door passage"
        }
        val bot = context.bot
        repeat(20) {
            if (context.arrived(leg, 0)) {
                return null
            }
            context.walk(leg.from, 0)?.let { return it }
            if (!waitFor(10.seconds) { context.find(position, id) != null }) {
                return "door $id at $position did not close"
            }
            val door = context.find(position, id) ?: return@repeat
            if (hardwood) {
                val west = position.translate(-1, 0)
                if (!HardwoodGrove.nativeDoor(door) ||
                    !(leg.from == west && leg.to == position || leg.from == position && leg.to == west)) {
                    return "unsupported hardwood grove gate direction"
                }
                if (leg.from == west && bot.inventory.computeAmountForId(HardwoodGrove.STICKS) < HardwoodGrove.FEE) {
                    return "the hardwood grove requires 100 carried trading sticks for each entry"
                }
            }
            val yanillePick = id == YanilleDoorAction.DOOR &&
                    YanilleDoorAction.isLocked(position, door.direction, bot.position)
            if (yanillePick && (bot.thieving.level < YanilleDoorAction.REQUIRED_LEVEL ||
                        !bot.inventory.contains(YanilleDoorAction.LOCKPICK))) {
                return "the door requires level 82 Thieving and a carried lockpick"
            }
            val towerPick = id == ChaosDruidTowerDoorAction.DOOR &&
                    ChaosDruidTowerDoorAction.isLocked(position, door.direction, bot.position)
            if (towerPick && bot.thieving.level < ChaosDruidTowerDoorAction.REQUIRED_LEVEL) {
                return "the door requires level ${ChaosDruidTowerDoorAction.REQUIRED_LEVEL} Thieving"
            }
            if (id in PriestInPeril.TEMPLE_DOORS && Doors.isEntering(position, door.direction, bot.position) &&
                !PriestInPeril.canEnterTemple(bot)) {
                return "the temple doors are locked until King Roald sends the player back"
            }
            val picking = yanillePick || towerPick
            if (id == MiningGuild.DOOR && bot.mining.level < MiningGuild.REQUIRED_LEVEL) {
                return "the door requires level 60 Mining"
            }
            if (id == FishingGuild.DOOR && !Doors.isEntering(position, door.direction, bot.position) &&
                !FishingGuild.canEnter(bot)) {
                return "the door requires level 68 Fishing"
            }
            if (id == CraftingGuild.DOOR && Doors.isEntering(position, door.direction, bot.position) &&
                !CraftingGuild.canEnter(bot)) {
                return "the door requires level 40 Crafting and a worn brown apron"
            }
            val gate = TaverleyJailDoor.forId(id)
            if (gate != null && Doors.isEntering(position, door.direction, bot.position)) {
                val key = bot.inventory.computeIndexForId(gate.key)
                if (key == -1) {
                    return "the gate requires a carried dusty key"
                }
                bot.output.useItemOnObject(key, gate.key, door)
            } else if (id == BrassKeyDoor.DOOR) {
                val key = bot.inventory.computeIndexForId(BrassKeyDoor.KEY)
                if (key == -1) {
                    return "the door requires a carried brass key"
                }
                bot.output.useItemOnObject(key, BrassKeyDoor.KEY, door)
            } else if (!context.handler.interactions.interactOnLeg(if (picking || hardwood) 2 else 1, door)) {
                return "could not reach door $id at $position"
            }
            if (context.awaitArrival(leg, 0, 4.seconds)) {
                return null
            }
        }
        return "could not cross door $id after 20 attempts"
    }
}
