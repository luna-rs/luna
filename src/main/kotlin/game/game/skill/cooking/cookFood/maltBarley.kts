package game.skill.cooking.cookFood

import api.predef.*
import api.predef.ext.*
import game.player.Animations
import game.player.Sound
import io.luna.game.model.item.Item

val barley = 6006
val barleyMalt = 6008

Cooking.RANGES.forEach { range ->
    useItem(barley).onObject(range) {
        if (plr.inventory.contains(usedItemIndex, barley)) {
            plr.inventory[usedItemIndex] = Item(barleyMalt)
            plr.animation(Animations.RANGE_COOKING)
            plr.playSound(Sound.FRY)
            plr.cooking.addExperience(1.0)
            plr.sendMessage("You roast the barley to make barley malt.")
        }
    }
}
