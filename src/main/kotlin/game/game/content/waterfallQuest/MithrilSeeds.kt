package game.content.waterfallQuest

import api.predef.ext.*
import api.predef.rand
import game.content.dwarfMulticannon.DwarfMulticannon
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType

/**
 * Grows temporary flowers from mithril seeds regardless of quest progress.
 *
 * @author lare96
 */
object MithrilSeeds {
    private const val FIRST_FLOWER = 2980
    private const val FIRST_BOUQUET = 2460
    private const val LIFETIME = 500
    private val directions = listOf(Direction.WEST, Direction.EAST, Direction.SOUTH, Direction.NORTH)

    // LostCityRS/Content 377-wip, general_use/scripts/mithril_seeds.rs2
    internal fun flowerId(roll: Int): Int = when {
        roll < 150 -> 2986
        roll < 900 -> FIRST_FLOWER + roll / 150
        roll < 998 -> FIRST_FLOWER
        roll == 998 -> 2987
        else -> 2988
    }

    fun plant(player: Player, slot: Int) {
        val world = player.world
        val tile = player.position
        if (tile.z in 0..1 && tile.x in 2729..2746 && tile.y in 3460..3476) {
            player.sendMessage("Party Pete won't be happy if you plant your flowers here.")
            return
        }
        if (DwarfMulticannon.inBank(tile) || world.collisionManager.isBlocked(tile, false) ||
            world.objects.findAll(tile).anyMatch { it.objectType == ObjectType.DEFAULT }) {
            player.sendMessage("You can't plant your flowers here.")
            return
        }
        if (!player.inventory.remove(slot, Item(WaterfallQuest.MITHRIL_SEEDS))) return
        val flowers = GameObject.createDynamic(player.context, flowerId(rand(1000)), tile, ObjectType.DEFAULT,
            ObjectDirection.WEST, ChunkUpdatableView.globalView())
        if (!world.addObject(flowers)) {
            player.inventory.add(Item(WaterfallQuest.MITHRIL_SEEDS))
            return
        }
        world.scheduleOnce(LIFETIME) { world.removeObject(flowers) }
        player.sendMessage("You open the small mithril case.")
        player.sendMessage("You drop a seed by your feet.")
        if (!player.walking.isLocked) directions.firstOrNull { player.navigator.step(it, false) }
        player.actions.submit(object : LockedAction(player, false, 1) {
            override fun run(): Boolean {
                player.face(tile)
                player.newDialogue().options("Pick the flowers.", { pick(it, flowers) }, "Leave the flowers.", {}).open()
                return true
            }
        })
    }

    private fun pick(player: Player, flowers: GameObject) {
        if (flowers.state != EntityState.ACTIVE || !player.position.isWithinDistance(flowers.position, 1)) return
        // The flower objects are consecutive, while each bouquet is followed by its noted item.
        val bouquet = Item(FIRST_BOUQUET + 2 * (flowers.id - FIRST_FLOWER))
        if (!player.inventory.add(bouquet)) {
            player.sendMessage("You have no free space in your pack.")
            return
        }
        player.world.removeObject(flowers)
        player.animation(Animation(827))
        player.sendMessage("You pick the flowers.")
    }
}
