package game.content.clockTower

import api.predef.ext.addObject
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import game.obj.doors.DoorType
import game.obj.doors.Doors
import game.obj.doors.QuestDoors
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/** Public dungeon mechanisms shared by the quest and ordinary visitors. */
object ClockTowerDungeon {
    const val LADDER_DOWN = 1754
    const val LADDER_UP = 1755
    const val RAT_POISON = 24
    const val TROUGH = 40
    const val SECRET_WALL = 1586
    const val EAST_GATE = 37
    const val WEST_GATE = 39
    const val WORKING_LEVER = 33
    const val DUMMY_LEVER = 34
    const val WORKING_LEVER_PULLED = 35
    const val DUMMY_LEVER_PULLED = 36

    val cellarLadder = Position(2566, 9642)
    val blueEntrance = Position(2621, 3261)
    val blueLadder = Position(2572, 9631)
    val whiteLadder = Position(2575, 9655)
    val secretWall = Position(2575, 9631)
    val eastGate = Position(2595, 9657)
    val westGate = Position(2579, 9656)
    val workingLever = Position(2591, 9661)
    val trough = Position(2586, 9654)
    val ratPoison = Position(2564, 9662)

    private const val LEVER_TICKS = 500
    private const val DUNGEON_RAT = 224
    private val eastGateType = DoorType(EAST_GATE, 1540, null, Sound.GRATE_OPEN, null, LEVER_TICKS)

    fun pushWall(player: Player, wall: GameObject) {
        if (wall.position == secretWall) QuestDoors.cross(player, wall)
    }

    fun pull(player: Player, lever: GameObject) {
        val next = when (lever.id) {
            WORKING_LEVER -> WORKING_LEVER_PULLED
            WORKING_LEVER_PULLED -> WORKING_LEVER
            DUMMY_LEVER -> DUMMY_LEVER_PULLED
            else -> DUMMY_LEVER
        }
        val world = player.world
        val working = lever.position == workingLever
        if (working && Doors.isPassageBusy(eastGate)) return
        player.animation(Animation(834))
        player.playSound(Sound.LEVER)

        if (!world.removeObject(lever)) return
        val replacement = world.addObject(next, lever.position, lever.objectType, lever.direction)
        if (next == WORKING_LEVER_PULLED || next == DUMMY_LEVER_PULLED) {
            world.scheduleOnce(LEVER_TICKS) {
                if (world.removeObject(replacement)) world.addObject(lever.id, lever.position, lever.objectType, lever.direction)
            }
        }
        if (!working) return

        val opening = next == WORKING_LEVER_PULLED
        val gateTile = if (opening) eastGate else eastGate.translate(1, 0)
        val gateId = if (opening) EAST_GATE else eastGateType.open
        val gate = world.objects.findAll(gateTile).filter { it.id == gateId }.findFirst().orElse(null) ?: return
        val swap = Doors.singleSwap(gate, eastGateType, opening) ?: return
        if (!world.removeObject(gate)) return
        val moved = world.addObject(swap.id, swap.position, gate.objectType, swap.direction)
        player.playSound(if (opening) Sound.GRATE_OPEN else Sound.GRATE_CLOSE)
        if (opening) {
            world.scheduleOnce(LEVER_TICKS) {
                if (world.removeObject(moved)) world.addObject(gate.id, gate.position, gate.objectType, gate.direction)
            }
        }
    }

    fun poison(player: Player, slot: Int) {
        if (ClockTower.troughPoisoned(player)) {
            player.sendMessage("You've already poisoned the rat food.")
            return
        }
        if (!player.isAlive || !player.inventory.contains(slot, RAT_POISON) ||
            !player.inventory.remove(slot, Item(RAT_POISON))) return
        ClockTower.markTrough(player)
        player.sendMessage("The rats swarm towards the poisoned food and devour it.")
        player.sendMessage("They smash against the gates in panic.")
        val world = player.world
        for (rat in world.locator.findNpcs(trough, 10) {
            it.id == DUNGEON_RAT && it.state == EntityState.ACTIVE && it.isAlive && !it.combat.inCombat()
        }) {
            rat.navigator.navigate(trough.translate(0, 1), false)
            world.scheduleOnce(4) {
                if (rat.state != EntityState.ACTIVE || !rat.isAlive || rat.combat.inCombat()) return@scheduleOnce
                rat.navigator.navigate(westGate.translate(1, 0), false)
                world.scheduleOnce(6) death@{
                    if (rat.state != EntityState.ACTIVE || !rat.isAlive || rat.combat.inCombat()) return@death
                    rat.animation(Animation(rat.combatDef().deathAnimation))
                    world.scheduleOnce(1) {
                        if (rat.state == EntityState.ACTIVE && rat.isAlive && !rat.combat.inCombat()) {
                            rat.despawn()
                            world.scheduleOnce(rat.respawnTicks.coerceAtLeast(1)) { rat.respawn() }
                        }
                    }
                }
            }
        }
    }
}
