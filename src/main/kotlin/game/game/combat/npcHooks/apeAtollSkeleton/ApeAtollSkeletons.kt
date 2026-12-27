package game.combat.npcHooks.apeAtollSkeleton

import api.attr.Attr
import api.predef.*
import api.predef.ext.*
import game.item.greegree.Greegree
import game.skill.firemaking.Firemaking
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.ObjectType

/**
 * The level 142 skeletons of the Ape Atoll Dungeon. The bones they leave shake on the floor: a while after a player's
 * last kill, a skeleton climbs back out of the bones on each tile around that player and goes for them. Only one pile
 * on a tile rises at a time, so the rest wait for the next kill. A risen skeleton that nobody kills falls apart after
 * a while and its bones burn. The bones crumble to dust when carried out of the dungeon.
 *
 * @author TheLining
 */
object ApeAtollSkeletons {

    /**
     * The skeleton.
     */
    const val SKELETON = 1471

    /**
     * The shaking bones a skeleton leaves.
     */
    const val BONES = 3187

    /**
     * The pile of burning bones that a risen skeleton falls into when its time is up.
     */
    private const val BURNING_BONES = 3862

    /**
     * A skeleton's death played backwards.
     */
    private const val RISE_ANIMATION = 1417

    /**
     * How long [RISE_ANIMATION] takes.
     */
    private const val RISE_TICKS = 1

    /**
     * How long after a player's last kill the bones around them rise.
     */
    private const val RISE_DELAY = 10

    /**
     * How long a risen skeleton lasts, just under two minutes.
     */
    private const val RISEN_TICKS = 195

    /**
     * How long a skeleton's bones burn.
     */
    private const val BURN_TICKS = 50

    /**
     * The Ape Atoll Dungeon.
     */
    private val DUNGEON = Area.of(2688, 9088, 2815, 9151, -1)

    /**
     * The tick of the player's last skeleton kill.
     */
    private var Player.lastSkeletonKill by Attr.long { -1L }

    /**
     * Whether a risen skeleton is dying because its time is up, and not because it was killed.
     */
    var Npc.isSpent by Attr.boolean()
        private set

    /**
     * Notes that [plr] killed a skeleton. Each kill puts back the moment the bones around them rise.
     */
    fun killed(plr: Player) {
        val tick = world.currentTick
        if (plr.lastSkeletonKill == tick) {
            return
        }
        plr.lastSkeletonKill = tick
        world.scheduleOnce(RISE_DELAY) { if (plr.lastSkeletonKill == tick) raise(plr) }
    }

    /**
     * Turns the bones [plr] is carrying to ashes once they're out of the dungeon.
     */
    fun crumble(plr: Player) {
        if (!DUNGEON.contains(plr.position) && plr.inventory.replaceAll(BONES, Firemaking.ASHES) > 0) {
            plr.sendMessage("The skeleton bones you are carrying crumble to dust.")
        }
    }

    /**
     * Raises a skeleton from the bones on each tile around [plr], one pile per tile.
     */
    private fun raise(plr: Player) {
        if (plr.state != EntityState.ACTIVE || !plr.isAlive || !DUNGEON.contains(plr.position)) {
            return
        }
        val piles = world.locator.findItems(plr, 1) { it.id == BONES && it.isVisibleTo(plr) }
        piles.distinctBy { it.position }.forEach { rise(it, plr) }
    }

    /**
     * Puts a skeleton where [pile] lies. It attacks [plr], and falls apart when its time is up.
     */
    private fun rise(pile: GroundItem, plr: Player) {
        val skeleton = Npc(plr.context, SKELETON, pile.position)
        skeleton.respawnTicks = -1
        if (!world.npcs.add(skeleton)) {
            return
        }
        world.removeItem(pile)
        skeleton.animation(Animation(RISE_ANIMATION))
        // Held while it climbs out, or its first swing would replace the animation.
        skeleton.lock(RISE_TICKS) {
            if (skeleton.isAlive && plr.state == EntityState.ACTIVE && plr.isAlive && !Greegree.disguises(plr)) {
                skeleton.combat.attack(plr)
            }
        }
        world.scheduleOnce(RISEN_TICKS) {
            if (skeleton.state == EntityState.ACTIVE && skeleton.isAlive) {
                skeleton.isSpent = true
                skeleton.health = 0
            }
        }
    }

    /**
     * Leaves burning bones where a spent skeleton fell, unless something is on the tile already.
     */
    fun burn(position: Position) {
        if (blocked(position)) {
            return
        }
        val fire = world.addObject(BURNING_BONES, position)
        world.scheduleOnce(BURN_TICKS) { world.removeObject(fire) }
    }

    /**
     * Whether something already stands on [position].
     */
    private fun blocked(position: Position): Boolean =
        world.objects.findAll(position).anyMatch { it.objectType == ObjectType.DEFAULT }
}
