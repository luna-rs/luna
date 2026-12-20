package game.skill.smithing.smithBar

import api.predef.*
import api.predef.ext.*
import game.player.Animations
import game.player.Sound
import game.skill.smithing.Smithing
import io.luna.game.action.impl.ItemContainerAction.InventoryAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator

/**
 * An [InventoryAction] implementation that handles the smithing action.
 *
 * @author lare96
 */
class SmithAction(plr: Player, val table: SmithingTable, val makeItem: SmithingItem, times: Int, private val anvil: GameObject) :
    InventoryAction(plr, true, 5, times) {

    /**
     * The item that will be made.
     */
    private val item = makeItem.item

    /**
     * The bar that will be used to make the item.
     */
    private val barType = makeItem.barType

    override fun executeIf(start: Boolean): Boolean = when {
        !ClientPacketValidator.reaches(mob, anvil, InteractionPolicy.STANDARD_SIZE) -> false
        mob.smithing.level < makeItem.level -> {
            mob.sendMessage("You need a Smithing level of ${makeItem.level} to make this.")
            false
        }

        !mob.inventory.contains(Smithing.HAMMER) -> {
            mob.sendMessage("You need a hammer to smith items.")
            false
        }

        else -> true
    }

    override fun execute() {
        mob.playSound(Sound.ANVIL_4)
        mob.animation(Animations.SMITH)
        mob.sendMessage("You make the ${makeItem.item.itemDef.name}.")
        mob.smithing.addExperience(barType.xp * table.bars)
    }

    override fun add(): MutableList<Item> = arrayListOf(item)
    override fun remove(): MutableList<Item> = arrayListOf(Item(barType.id, table.bars))
}
