package game.skill.cooking.brewing

import api.predef.*
import io.luna.game.event.impl.LoginEvent
import io.luna.game.task.Task

world.schedule(object : Task(false, 100) {
    override fun execute() {
        world.players.filterNotNull().forEach { AleBrewing.update(it) }
    }
})

on(LoginEvent::class) { AleBrewing.update(plr, force = true) }

Brewery.entries.forEach { site ->
    val ingredients = listOf(BrewingBatch.WATER, BrewingBatch.MALT, BrewingBatch.YEAST) +
        BrewRecipe.entries.map { it.ingredient }
    ingredients.forEach { id ->
        useItem(id).onObject(site.vat) { AleBrewing.add(plr, site, usedItemIndex, id) }
    }
    object1(site.valve) { AleBrewing.turnValve(plr, site) }
    object1(site.barrel) { AleBrewing.useBarrel(plr, site) }
    listOf(BrewingBatch.GLASS, BrewingBatch.KEG).forEach { id ->
        useItem(id).onObject(site.barrel) { AleBrewing.draw(plr, site, usedItemIndex, id) }
    }
    npc1(site.brewer) { AleBrewing.talk(plr, site) }
    useItem(BrewingBatch.POT).onNpc(site.brewer) { AleBrewing.buyYeast(plr, site, usedItemIndex) }
}

useItem(BrewingBatch.APPLE).onObject(7403) {
    Brewery.atPress(gameObject.position)?.let { AleBrewing.pressApples(plr, it) }
}
useItem(BrewingBatch.BUCKET).onObject(7406) {
    Brewery.atPress(gameObject.position)?.let { AleBrewing.drawMush(plr, it, usedItemIndex) }
}
useItem(946).onItem(5980) {
    AleBrewing.hollowCalquat(plr, if (targetItemId == 5980) targetItemIndex else usedItemIndex)
}
