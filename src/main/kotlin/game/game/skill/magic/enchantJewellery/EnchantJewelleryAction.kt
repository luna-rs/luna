package game.skill.magic.enchantJewellery

import api.predef.*
import api.predef.ext.*
import game.content.randomEvents.RandomEvents
import game.skill.magic.Magic
import game.skill.magic.Magic.castDelay
import io.luna.game.action.impl.QueuedAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

/**
 * Enchants jewellery through the native queued action. Successful conversions offer Lost City's
 * general random-event pool one tick later, after the item replacement, rune cost and experience.
 * The supplied source handles enchantment levels one through five; onyx retains its general timer.
 *
 * @author lare96
 */
class EnchantJewelleryAction(plr: Player, private val itemIndex: Int, private val type: EnchantJewelleryType,
                             private val target: Item) :
    QueuedAction<Player>(plr, plr.castDelay, 3) {

    override fun execute() {
        if (mob.inventory[itemIndex] !== target) return
        val removeItems = Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR)
        if (removeItems != null) {
            val itemId = target.id
            val enchantItem = type.enchantMap[itemId]
            if (enchantItem == null) {
                mob.sendMessage("Nothing interesting happens.")
                return
            }
            val prepared = mob.inventory.workingCopy()
            if (!prepared.removeExactly(itemIndex, target.withAmount(1)) ||
                !removeItems.all { prepared.removeExactly(it) }) return
            val product = Item(enchantItem.id)
            if (prepared[itemIndex] == null) prepared[itemIndex] = product
            else if (!prepared.addExactly(product)) return
            mob.inventory.replaceContents(prepared)
            mob.magic.addExperience(type.xp)
            mob.animation(enchantItem.animation)
            mob.graphic(enchantItem.graphic)
            mob.playSound(enchantItem.sound)
            if (itemId == 1702) {
                mob.sendMessage("You successfully enchant the dragonstone amulet.");
            } else {
                mob.sendMessage("You successfully enchant the ${itemName(itemId).lowercase()}.");
            }
            mob.tabs.show(TabIndex.MAGIC)
            if (type != EnchantJewelleryType.LVL_6) {
                world.scheduleOnce(1) { RandomEvents.offerGeneral(mob) }
            }
        }
    }
}
