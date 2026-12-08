package game.content.witchsHouse

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import game.content.witchsHouse.WitchsHouse as Quest
import game.content.witchsHouse.WitchsHouse.mouseDoorReset
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Graphic
import game.player.Sound

/**
 * Nora's patrol and the mouse that operates her garden door.
 *
 * @author lare96
 */
object WitchsGarden {
    private val patrol = listOf(2930, 2921, 2912, 2904, 2912, 2921).map { Position(it, 3463) }
    private var Player.luredMouse by Attr.nullableObj(Npc::class)

    fun mouse(player: Player): Npc? = player.luredMouse?.takeIf { it.state == EntityState.ACTIVE }

    fun lureMouse(player: Player, slot: Int): Boolean {
        if (mouse(player) != null) {
            player.sendMessage("The mouse is already out of its hole.")
            return true
        }
        val mouse = Npc(player.context, Quest.MOUSE, Quest.mouseHole)
        mouse.respawnTicks = -1
        if (!player.world.npcs.add(mouse)) return false
        if (!player.inventory.remove(slot, Item(Quest.CHEESE))) {
            player.world.npcs.remove(mouse)
            return false
        }
        player.luredMouse = mouse
        player.sendMessage("A mouse smells the cheese and comes out of its hole.")
        player.world.scheduleOnce(50) { if (player.luredMouse === mouse) clearMouse(player) }
        return true
    }

    fun attachMagnet(player: Player, target: Npc, slot: Int) {
        if (mouse(player) !== target || !Quest.active(player) || Quest.openedMouseDoor(player) ||
            Quest.stage(player) < Quest.FOUND_MAGNET || !player.inventory.remove(slot, Item(Quest.MAGNET))) return
        player.mouseDoorReset = false
        Quest.advance(player, Quest.MOUSE_DOOR)
        clearMouse(player)
        player.sendMessage("You attach the magnet to the mouse's harness.")
        player.sendMessage("The mouse slips away. You hear the garden door unlock.")
    }

    fun clearMouse(player: Player) {
        val mouse = player.luredMouse ?: return
        player.luredMouse = null
        if (mouse.state == EntityState.ACTIVE) player.world.npcs.remove(mouse)
    }

    fun startPatrol(world: World) {
        var index = 0
        var casting = false
        world.schedule(1) {
            val nora = world.locator.findNpcs(patrol[3], 32) { it.id == Quest.NORA }.firstOrNull()
            if (nora == null || casting) return@schedule
            val target = world.locator.findPlayers(nora, 3) {
                it.isAlive && !it.isLocked && Quest.active(it) && exposed(nora, it.position)
            }.firstOrNull()
            if (target != null) {
                casting = true
                nora.navigator.cancel()
                nora.walking.clear()
                nora.face(target.position)
                nora.speak("Stop! Thief!")
                target.navigator.cancel()
                target.walking.clear()
                target.overlays.closeWindows()
                target.lock(4)
                world.scheduleOnce(1) {
                    nora.speak("Klarata... Sepptento... Valkan!")
                    nora.graphic(Graphic(108, 92))
                    if (target.state == EntityState.ACTIVE) {
                        target.playSound(Sound.CURSE_ALL)
                        target.graphic(Graphic(110, 124, 100))
                    }
                }
                world.scheduleOnce(4) {
                    if (target.state == EntityState.ACTIVE && target.isAlive && Quest.active(target)) Quest.lostToNora(target)
                    casting = false
                }
            } else if (nora.position == patrol[index]) {
                index = (index + 1) % patrol.size
            } else if (nora.walking.isEmpty && nora.navigator.currentPending == null) {
                nora.navigator.navigate(patrol[index], false)
            }
        }
    }

    internal fun exposed(nora: Npc, tile: Position): Boolean {
        if (tile.z != 0 || tile.x !in 2901..2933 || tile.y !in 3459..3473 ||
            tile.x < 2908 && tile.y > Quest.backDoor.y || !tile.isWithinDistance(nora.position, 3)) return false
        if (tile.y == nora.y || hasHedgeCover(nora.world, tile)) return false
        return nora.world.collisionManager.reachedLineOfSight(nora.position, tile, 1, 1, 3)
    }

    internal fun hasHedgeCover(world: World, tile: Position): Boolean {
        val dy = tile.y - patrol.first().y
        if (dy == 0) return false
        val cover = tile.translate(0, if (dy > 0) -1 else 1)
        return world.locator.findObjectsOnTile(cover) { it.id == 1116 || dy > 0 && it.id == 1117 }.isNotEmpty()
    }
}
