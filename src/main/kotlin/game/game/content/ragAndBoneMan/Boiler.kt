package game.content.ragAndBoneMan

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.scheduleOnce
import game.content.ragAndBoneMan.RagAndBoneMan.Bone
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * Player-local pot-boiler. The cache selects the visible object from varp 716.
 * The saved deadline lets the vinegar finish boiling across a logout.
 *
 * @author lare96
 */
object Boiler {
    const val BASE = 14004
    const val EMPTY = 0
    const val WOOD = 1
    const val LOADED = 2
    const val BURNING = 3
    const val READY = 4
    const val POT = 1931
    const val JUG = 1935
    const val VINEGAR = 7810
    const val FILLED = 7811
    const val TINDERBOX = 590
    const val LOGS = 1511
    val site = Position(3360, 3505)
    val logs = setOf(LOGS, 1521, 1519, 1517, 1515, 1513, 6333, 6332, 2862)
    private var Player.boilsAt by Attr.long().persist("rag_bone_boils_at")
    // The 377 pot-boiler varbit spans bits 21..28. The adjacent pot field stores a one-based bone index.
    private val varp = PersistentVarp.RAG_BOILER

    /**
     * Registers the persistent deadline before the first character is read.
     */
    fun initialize() = Unit
    fun state(player: Player) = player.varpManager.getValue(varp) ushr 21 and 255

    fun loaded(player: Player): Int? {
        val index = player.varpManager.getValue(varp) ushr 5 and 1023
        return Bone.values().getOrNull(index - 1)?.pot
    }

    private fun update(player: Player, state: Int, pot: Int? = loaded(player)) {
        val index = Bone.values().indexOfFirst { it.pot == pot } + 1
        val other = player.varpManager.getValue(varp) and ((255 shl 21) or (1023 shl 5)).inv()
        player.varpManager.setAndSendValue(varp, other or (state shl 21) or (index shl 5))
    }

    fun pour(player: Player) {
        if (!player.inventory.contains(POT) || !player.inventory.replace(VINEGAR, JUG)) return
        player.inventory.replace(POT, FILLED)
        player.sendMessage("You pour the vinegar into the pot.")
    }

    fun soak(player: Player, bone: Bone) {
        if (RagAndBoneMan.stage(player) != RagAndBoneMan.COLLECTING || bone.delivered(player)) {
            player.sendMessage("The Odd Old Man doesn't need this bone.")
            return
        }
        if (!player.inventory.contains(bone.raw) || !player.inventory.replace(FILLED, bone.pot)) return
        player.inventory.remove(bone.raw)
        player.sendMessage("You put the bone in the vinegar.")
    }

    fun use(player: Player, item: Int) {
        if (RagAndBoneMan.stage(player) != RagAndBoneMan.COLLECTING) {
            player.sendMessage("I should ask the Odd Old Man about his collection first.")
            return
        }
        if (!player.isAlive || !player.inventory.contains(item)) return
        when (state(player)) {
            EMPTY -> {
                if (item !in logs) return player.sendMessage("Put some logs under the boiler first.")
                if (!player.inventory.remove(item)) return
                update(player, WOOD)
                player.sendMessage("You stack the logs beneath the boiler.")
            }
            WOOD -> {
                if (Bone.values().none { it.pot == item }) return player.sendMessage("Hang a pot of bone in vinegar first.")
                if (!player.inventory.remove(item)) return
                update(player, LOADED, item)
                player.sendMessage("You hang the pot above the logs.")
            }
            LOADED -> {
                if (item != TINDERBOX) return player.sendMessage("Use a tinderbox to light the logs.")
                if (loaded(player) == null) return
                player.animation(Animation(733))
                player.boilsAt = System.currentTimeMillis() + 12_000L
                update(player, BURNING)
                player.sendMessage("You light the logs. The vinegar begins to bubble.")
                resume(player)
            }
            BURNING -> player.sendMessage("The vinegar is still boiling.")
            READY -> player.sendMessage("Remove the clean bone first.")
        }
    }

    fun resume(player: Player) {
        if (state(player) != BURNING) return
        val remaining = player.boilsAt - System.currentTimeMillis()
        if (remaining <= 0) {
            update(player, READY)
            player.boilsAt = 0L
            player.sendMessage("The last of the vinegar boils away.")
        } else {
            player.world.scheduleOnce(((remaining + 599) / 600).toInt().coerceIn(1, 20)) {
                if (player.state == EntityState.ACTIVE) resume(player)
            }
        }
    }

    fun remove(player: Player) {
        val pot = loaded(player) ?: return
        val inventory = player.inventory
        when (state(player)) {
            LOADED -> {
                if (!inventory.add(pot)) return player.sendMessage("I need room for the pot.")
                update(player, WOOD, null)
                player.sendMessage("You lift the pot off the unlit logs.")
            }
            BURNING -> player.sendMessage("It's still too hot to touch.")
            READY -> {
                if (inventory.computeRemainingSize() < 2) {
                    player.sendMessage("I need two free spaces for the pot and bone.")
                    return
                }
                inventory.addAll(listOf(Item(pot + 1), Item(POT)))
                update(player, EMPTY, null)
                player.sendMessage("You take the clean bone and the empty pot.")
            }
        }
    }
}
