package game.content.desertHeat

import api.predef.*
import io.luna.game.event.impl.UseItemEvent.ItemOnObjectEvent
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject

for (skin in Waterskins.refillable) {
    for (vessel in Waterskins.vessels.keys) {
        useItem(skin).onItem(vessel) {
            if (usedItemId == skin) Waterskins.pour(plr, usedItemIndex, targetItemIndex)
            else Waterskins.pour(plr, targetItemIndex, usedItemIndex)
        }
    }
}

object1(Waterskins.HEALTHY) {
    Waterskins.cut(plr, gameObject, plr.equipment[Equipment.WEAPON]?.id)
}

// Resolve the object's reach before checking whether the selected item has a slash attack.
on(ItemOnObjectEvent::class, interaction = { _, target ->
    if (target is GameObject && (target.id == Waterskins.HEALTHY || target.id == Waterskins.DRY)) {
        InteractionPolicy.STANDARD_SIZE
    } else InteractionPolicy.UNSPECIFIED
}).filter { objectId == Waterskins.HEALTHY || objectId == Waterskins.DRY }
    .then {
        if (plr.inventory.contains(usedItemIndex, usedItemId)) Waterskins.cut(plr, gameObject, usedItemId)
    }
