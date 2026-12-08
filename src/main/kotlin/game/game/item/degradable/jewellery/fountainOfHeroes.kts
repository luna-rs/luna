package game.item.degradable.jewellery

import api.predef.*
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The Fountain of Heroes object id.
 */
val FOUNTAIN_OF_HEROES = 2638

/**
 * The amulets that can be recharged at the fountain: uncharged, and glory (1) to (3).
 */
val RECHARGEABLE_GLORIES = listOf(1704, 1706, 1708, 1710)

/**
 * A chatbox box that shows an item next to some text, without giving the item.
 */
class GloryChargedDialogue(private val itemId: Int, private val text: String) : DialogueInterface(306) {
    override fun init(plr: Player): Boolean {
        plr.sendText(text, 308)
        plr.queue(WidgetItemModelMessageWriter(307, 200, itemId))
        return true
    }
}

for (id in RECHARGEABLE_GLORIES) {
    useItem(id).onObject(FOUNTAIN_OF_HEROES) {
        if (plr.inventory[usedItemIndex]?.id != usedItemId) {
            return@onObject
        }
        val chargedId = TeleportJewellery.AMULET_OF_GLORY.items.first()
        var recharged = 0
        val inventory = plr.inventory
        inventory.startBulkUpdate()
        try {
            for (glory in RECHARGEABLE_GLORIES) {
                recharged += inventory.replaceAll(glory, chargedId)
                recharged += plr.equipment.replaceAll(glory, chargedId)
            }
        } finally {
            inventory.finishBulkUpdate()
        }
        val amulets = if (recharged == 1) "the amulet" else "your amulets"
        val pronoun = if (recharged == 1) "it" else "them"
        val dip = "You dip $amulets in the fountain...you feel a power"
        val charge = "emanating from $pronoun."
        val teleport = "You can now rub $amulets to teleport and"
        val mining = "wear $pronoun to get more gems whilst mining."
        plr.sendMessage("$dip $charge")
        plr.sendMessage("$teleport $mining")
        plr.overlays.open(GloryChargedDialogue(chargedId, "$dip\\n$charge\\n@dbl@Effect:@bla@ $teleport\\n$mining"))
    }
}
