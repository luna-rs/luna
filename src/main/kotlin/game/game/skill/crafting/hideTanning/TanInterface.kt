package game.skill.crafting.hideTanning

import game.skill.crafting.hideTanning.Hide.*
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import io.luna.net.msg.out.WidgetTextMessageWriter

/**
 * The interface opened when tanning hides.
 *
 * @author lare96
 */
class TanInterface(val tanner: Npc) : StandardInterface(14670) {

    companion object {

        /** NPCs with implemented talk and trade tanning handlers, shared with bot selection. */
        val TANNER_IDS = setOf(804, 2824, 1041)

        /**
         * A list of hides displayed on the interface.
         */
        val HIDES = listOf(
                SOFT_LEATHER,
                HARD_LEATHER,
                SWAMP_SNAKESKIN,
                SNAKESKIN,
                GREEN_D_LEATHER,
                BLUE_D_LEATHER,
                RED_D_LEATHER,
                BLACK_D_LEATHER
        )

        /**
         * A map of hides to the make all button.
         */
        val hideToMakeAll = HashMap<Hide, Int>()
    }

    override fun onOpen(plr: Player) {
        var nameWidget = 14777
        var costWidget = 14785
        var modelWidget = 14769
        for (it in HIDES) {
            plr.queue(WidgetTextMessageWriter(it.displayName, nameWidget++))
            plr.queue(WidgetTextMessageWriter("${it.cost} coins", costWidget++))
            plr.queue(WidgetItemModelMessageWriter(modelWidget++, 250, it.hide))
        }
    }
}