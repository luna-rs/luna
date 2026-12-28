package game.skill.cooking.cookFood

import api.attr.Attr
import api.predef.*
import game.skill.cooking.prepareFood.IncompleteFood
import io.luna.game.action.impl.ItemContainerAction.InventoryAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.task.TaskState

/**
 * Each successful mix resets the shared fermentation timer for inventory and banked wine.
 *
 * @author lare96
 */
class MakeWineActionItem(plr: Player, amount: Int) : InventoryAction(plr, true, 1, amount) {

    companion object {

        /**
         * An attribute holding the wine fermenting task.
         */
        var Player.wineFermentTask by Attr.nullableObj(FermentWineTask::class)

        /**
         * A reference to the wine data.
         */
        val WINE = IncompleteFood.UNFERMENTED_WINE
    }

    override fun remove(): MutableList<Item> = arrayListOf(Item(1987), Item(1937))

    override fun add(): MutableList<Item> = arrayListOf(Item(WINE.id))

    override fun executeIf(start: Boolean): Boolean = when {
        mob.cooking.level < WINE.lvl -> {
            mob.sendMessage("You need a Cooking level of ${WINE.lvl} to make this.")
            false
        }

        else -> true
    }

    override fun execute() {
        mob.sendMessage("You add the grapes to the jug of water.")
        
        val task = mob.wineFermentTask
        if (task == null || task.state == TaskState.IDLE || task.state == TaskState.CANCELLED) {
            val freshTask = FermentWineTask(mob)
            freshTask.resetTimer()
            mob.wineFermentTask = freshTask
            world.schedule(freshTask)
        } else {
            task.resetTimer()
        }
    }
}
