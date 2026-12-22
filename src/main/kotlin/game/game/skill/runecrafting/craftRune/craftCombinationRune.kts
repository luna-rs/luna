package game.skill.runecrafting.craftRune

import api.predef.*

// The brought runes or their talisman are used on the altar of the other element.
CombinationRunecrafting.Recipe.entries.forEach { recipe ->
    for (used in listOf(recipe.brought.id, recipe.talisman)) {
        useItem(used).onObject(recipe.altar.insideAltarObject) {
            CombinationRunecrafting.craft(plr, recipe)
        }
    }
}
