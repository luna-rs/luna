package game.skill.farming

import api.predef.*

listOf(ProduceContainer.BASKET, ProduceContainer.SACK).forEach { emptyId ->
    item1(emptyId) { ProduceContainer.fillEmpty(plr, index, emptyId) }
}

ProduceContainer.entries.forEach { container ->
    for (amount in 0..container.limit) {
        val containerId = container.itemId(amount)
        useItem(container.produceId).onItem(containerId) {
            val usingContainer = usedItemId == containerId
            val containerSlot = if (usingContainer) usedItemIndex else targetItemIndex
            val produceSlot = if (usingContainer) targetItemIndex else usedItemIndex
            container.fill(plr, containerSlot, amount, produceSlot)
        }
        if (amount > 0) {
            item1(containerId) { container.fill(plr, index, amount) }
            item2(containerId) { container.removeOne(plr, index, amount) }
        }
    }
}
