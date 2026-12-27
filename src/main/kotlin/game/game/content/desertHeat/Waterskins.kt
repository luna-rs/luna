package game.content.desertHeat

import api.predef.woodcutting
import game.obj.entrances.Entrances
import game.obj.webs.Web
import game.player.Sound
import game.skill.Skills
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.SoundMessageWriter

/**
 * Water containers and Kharidian cactus cutting from Lost City's water_sources.rs2 and kharidian_cactus.rs2.
 *
 * @author lare96
 */
object Waterskins {
    const val FULL = 1823
    const val EMPTY = 1831
    val refillable = FULL + 2..EMPTY step 2
    val vessels = mapOf(1937 to 1935, 1921 to 1923, 1929 to 1925)

    const val HEALTHY = 2670
    const val DRY = 2671
    private const val REGROW_TICKS = 100

    /**
     * A carried jug, bowl or bucket supplies a single dose. Keep both items in the selected slots.
     */
    fun pour(plr: Player, skinSlot: Int, vesselSlot: Int) {
        val inventory = plr.inventory
        val skin = inventory.computeIdForIndex(skinSlot)
        if (skin !in refillable) return
        val empty = vessels[inventory.computeIdForIndex(vesselSlot)] ?: return
        inventory[vesselSlot] = Item(empty)
        inventory[skinSlot] = Item(skin - 2)
        plr.playSound(Sound.LIQUID)
    }

    /**
     * The first valid attempt dries the plant for everyone, even on a failed roll or with no skin.
     */
    fun cut(plr: Player, cactus: GameObject, tool: Int?) {
        val animation = tool?.let(Web::slashAnimation)
        if (animation == null) {
            plr.sendMessage("You need a knife or a slashing weapon to cut the cactus.")
            return
        }
        if (cactus.id != HEALTHY || !Entrances.replace(cactus, DRY, REGROW_TICKS)) {
            plr.sendMessage("This cactus is totally dry and has no fluid.")
            return
        }
        plr.animation(animation)
        plr.queue(SoundMessageWriter(Sound.HACKSWORD_SLASH.id, 1, 15))
        plr.playSound(Sound.LIQUID)
        if (Skills.success(30, 253, plr.woodcutting.level)) {
            topUp(plr)
            plr.woodcutting.addExperience(10.0)
        } else {
            plr.sendMessage("You fail to cut the cactus correctly and it gives no water this time.")
            plr.woodcutting.addExperience(0.4)
        }
    }

    /**
     * Cactus water goes into the first available skin in inventory order.
     */
    internal fun topUp(plr: Player) {
        val inventory = plr.inventory
        for (slot in 0 until inventory.capacity()) {
            val skin = inventory.computeIdForIndex(slot)
            if (skin in refillable) {
                inventory[slot] = Item(skin - 2)
                plr.sendMessage("You top up your waterskin with water from the cactus.")
                return
            }
        }
        plr.sendMessage("You have no room in your waterskins for the water.")
    }
}
