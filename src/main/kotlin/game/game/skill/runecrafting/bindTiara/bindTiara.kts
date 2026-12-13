package game.skill.runecrafting.bindTiara

import api.predef.*
import game.skill.runecrafting.craftRune.CraftableRune
import game.skill.runecrafting.enterAltar.Altar
import game.skill.runecrafting.equipTiara.Tiara
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * Binds a plain tiara and [altar]'s talisman into the altar's tiara. The new tiara takes the slot of the item that was
 * used on the altar.
 */
fun bind(plr: Player, usedId: Int, usedIndex: Int, altar: Altar) {
    val inv = plr.inventory
    if (inv[usedIndex]?.id != usedId) {
        return
    }
    val otherId = if (usedId == Tiara.PLAIN) altar.talisman else Tiara.PLAIN
    if (!inv.contains(otherId)) {
        if (usedId == Tiara.PLAIN) {
            val talisman = itemName(altar.talisman)
            val article = if (talisman.first().lowercaseChar() in "aeiou") "an" else "a"
            plr.sendMessage("You need $article $talisman to bind a ${itemName(Tiara.PLAIN)} here.")
        } else {
            plr.sendMessage("You need a ${itemName(Tiara.PLAIN)} to bind your talisman.")
        }
        return
    }
    if (inv.remove(Item(otherId))) {
        inv.set(usedIndex, Item(altar.tiara))
        plr.runecrafting.addExperience(Tiara.BIND_EXPERIENCE.getValue(altar))
        plr.sendMessage("You bind the power of the talisman into your ${itemName(Tiara.PLAIN)}.")
    }
}

CraftableRune.entries.forEach { rune ->
    val altar = rune.altar
    useItem(Tiara.PLAIN).onObject(rune.insideAltarObject) {
        bind(plr, usedItemId, usedItemIndex, altar)
    }
    useItem(altar.talisman).onObject(rune.insideAltarObject) {
        bind(plr, usedItemId, usedItemIndex, altar)
    }
}
