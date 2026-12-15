package game.item.consumable.food

import api.predef.*
import game.player.item.consume.food.Food
import game.player.item.consume.food.Food.Companion.lastEat
import game.skill.cooking.brewing.BrewRecipe
import game.skill.cooking.brewing.BrewingBatch
import io.luna.game.action.impl.ConsumeAction
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation

/**
 * The food eating animation.
 */
val eatAnimation = Animation(829)

/**
 * Submits immediate food consumption through [ConsumeAction].
 *
 * A successful throttle check removes the item before applying its effects, healing, and attack delay. Food
 * submitted by client input therefore takes effect before that tick's incoming hits and outgoing combat.
 * A strong action or an active eating throttle prevents the item effects.
 *
 * @param plr The player eating the food.
 * @param eatItem The food item to remove from the inventory.
 * @param food The food definition supplying healing, effects, and the eating throttle.
 * @param index The inventory slot containing the item.
 * @param nextId The portion or empty container that remains after consumption.
 * @author lare96
 */
fun eat(plr: Player, eatItem: Item, food: Food, index: Int,
        nextId: Int? = food.getNextId(eatItem.id) ?: food.leftover) {
    plr.submitAction(object : ConsumeAction(plr, plr.lastEat, food.delay) {
        override fun execute() {
            val inv = plr.inventory
            if (inv.remove(index, eatItem)) {
                // Add next portion of item, or what is left once it is all eaten.
                if (nextId != null) {
                    inv.add(index, Item(nextId))
                }

                // Send consume messages.
                val name = food.formattedName
                plr.sendMessage(food.consumeMessage(name, eatItem.id))
                plr.animation(eatAnimation)
                plr.playSound(food.sound)
                food.effect(plr)
                plr.combat.addFoodDelay(
                    when (food) {
                        Food.KARAMBWAN -> 2
                        else -> 3
                    }
                )

                // Increase HP.
                val hp = plr.hitpoints
                if (hp.level < hp.staticLevel) {
                    hp.adjustLevel(food.heal)
                    food.healMessage(name)?.let { plr.sendMessage(it) }
                }
            }
        }
    })
}

// Initialize food eating event listeners here.
Food.ID_TO_FOOD.entries.forEach { (id, food) ->
    item1(id) { eat(plr, Item(id), food, index) }
}

// A keg dispenses one pint at a time, whether drunk or poured into an empty glass.
BrewRecipe.entries.filterNot { it == BrewRecipe.KELDA_STOUT }.forEach { brew ->
    for (mature in listOf(false, true)) {
        val glass = if (mature) brew.matureGlass else brew.glass
        val food = Food.ID_TO_FOOD.getValue(glass)
        for (pints in 1..4) {
            val keg = brew.keg(mature, pints)
            val next = if (pints == 1) BrewingBatch.KEG else brew.keg(mature, pints - 1)
            item1(keg) { eat(plr, Item(keg), food, index, next) }
            useItem(BrewingBatch.GLASS).onItem(keg) {
                val glassSlot = if (usedItemId == BrewingBatch.GLASS) usedItemIndex else targetItemIndex
                val kegSlot = if (usedItemId == keg) usedItemIndex else targetItemIndex
                val inv = plr.inventory
                if (inv.contains(glassSlot, BrewingBatch.GLASS) && inv.contains(kegSlot, keg)) {
                    inv[glassSlot] = Item(glass)
                    inv[kegSlot] = Item(next)
                }
            }
        }
    }
}
