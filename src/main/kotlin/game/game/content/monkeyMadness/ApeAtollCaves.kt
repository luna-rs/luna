package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import engine.combat.status.hooks.PoisonStatusEffect
import engine.obj.LadderDestination
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.model.LocalGraphic
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.CameraShakeMessageWriter
import io.luna.net.msg.out.ResetCameraMessageWriter

/**
 * The dangers of the tunnels under Ape Atoll: rocks shaken from the roof, poisoned spikes in the floor and walls,
 * and the sprung rocks that can only be crossed on a plank.
 *
 * @author TheLining
 */
object ApeAtollCaves {
    const val SPRING_ROCK = 4883
    const val PLANK = 960
    private const val WALL_SPIKES = 4882
    private const val CROSSING_PLANK = 4884
    private const val SPRING = 4885
    private const val FLOOR_SPIKES = 4886
    private const val SPIKES_RISE = 1420
    private const val SPEARS_OUT = 459
    private const val SPRING_RESET = 463
    private const val ROOF_COLLAPSE = 302
    private const val POISON = 3

    /**
     * The world tick of the next rock fall over this player.
     */
    private var Player.nextRockFall by Attr.long()

    private fun inTunnels(position: Position) = position.x in 2688..2815 && position.y in 9088..9151

    private fun withZooknock(position: Position) = position.x in 2801..2811 && position.y in 9137..9148

    /**
     * One tick underground for [player].
     */
    fun process(player: Player) {
        if (!player.isAlive || player.isLocked) return
        val here = player.position
        val standing = world.objects.findAll(here).filter { it.id == FLOOR_SPIKES || it.id == WALL_SPIKES || it.id == SPRING_ROCK }
            .findFirst().orElse(null)
        when (standing?.id) {
            FLOOR_SPIKES -> spiked(player, standing, SPIKES_RISE)
            WALL_SPIKES -> spiked(player, standing, SPEARS_OUT)
            SPRING_ROCK -> sprung(player, standing)
        }
        if (inTunnels(here)) rocks(player)
    }

    private fun spiked(player: Player, trap: GameObject, animation: Int) {
        player.overlays.closeWindows()
        if (player.status.isAntiPoison()) {
            player.sendMessage("You are immune to the poison coating the spikes.")
        } else {
            player.status.add(PoisonStatusEffect(player, POISON), true)
        }
        trap.animate(animation)
        player.playSound(Sound.FLOOR_SPIKES)
        player.speak("Ouch!")
        player.damage(player.health * 7 / 100 + 1)
    }

    private fun sprung(player: Player, rock: GameObject) {
        val spring = listOf(rock.position.translate(-1, 0), rock.position.translate(0, -1))
            .firstNotNullOfOrNull { tile -> world.objects.findAll(tile).filter { it.id == SPRING }.findFirst().orElse(null) }
        player.speak("Ouch!")
        player.damage(player.hitpoints.staticLevel * 8 / 100 + 1)
        world.scheduleOnce(1) { spring?.animate(SPRING_RESET) }
    }

    private fun rocks(player: Player) {
        val now = world.currentTick
        if (player.nextRockFall == 0L || player.nextRockFall > now + 30) player.nextRockFall = now + rand(20, 30)
        if (now < player.nextRockFall) return
        player.nextRockFall = now + rand(20, 30)
        if (withZooknock(player.position)) return
        for (camera in 0..2) player.queue(CameraShakeMessageWriter(camera, rand(2, 5), 0, 0))
        player.playSound(Sound.RUMBLING)
        world.scheduleOnce(3) {
            player.queue(ResetCameraMessageWriter())
            val under = player.position
            // A ledge overhead takes the fall instead.
            if (!player.isAlive || !inTunnels(under) || underLedge(under)) {
                return@scheduleOnce
            }
            LocalGraphic(player.context, ROOF_COLLAPSE, 0, 0, under, ChunkUpdatableView.localView(player)).display()
            player.damage(player.health * 3 / 100 + 1)
        }
    }

    /**
     * Whether [position] is under one of the rock ledges: the tile above it is part of the rock.
     */
    private fun underLedge(position: Position) =
        ctx.cache.mapIndexTable.getTile(position.translate(0, 0, 1)).isBlocked

    fun inspectSpringRock(player: Player) = player.talk {
        text("The rock appears to move slightly as you touch it... It's a trap! You don't see any way to disarm " +
            "it: maybe you can find a way to cross over it.")
    }

    /**
     * A plank laid over the sprung rock, and the player hurried across before it gives.
     */
    fun layPlank(player: Player, rock: GameObject, slot: Int) {
        if (player.inventory[slot]?.id != PLANK || player.isLocked) return
        val from = player.position
        val across = rock.position.translate(Integer.signum(rock.position.x - from.x),
            Integer.signum(rock.position.y - from.y))
        if (across == rock.position || !LadderDestination.canLand(across)) {
            player.sendMessage("You can't lay the plank across from here.")
            return
        }
        player.sendMessage("You place the plank across the flat rock...")
        player.animation(Animation(827))
        player.playSound(Sound.PUT_DOWN)
        MmScenes.timeline(player, null, 1 to { it: Player ->
            it.sendMessage("...and quickly walk over.")
            Entrances.replace(rock, CROSSING_PLANK, 5)
            it.move(across)
        })
    }
}
