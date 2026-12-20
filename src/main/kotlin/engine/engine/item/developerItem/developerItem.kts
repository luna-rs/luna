package engine.item.developerItem

import api.predef.*
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.UseItemEvent.*
import io.luna.game.model.mob.interact.InteractionPolicy

item1(DeveloperItemHandler.ITEM_ID) { DeveloperItemHandler.position(plr) }
item2(DeveloperItemHandler.ITEM_ID) { DeveloperItemHandler.automation(plr) }
item3(DeveloperItemHandler.ITEM_ID) { DeveloperItemHandler.navigation(plr) }
item4(DeveloperItemHandler.ITEM_ID) { DeveloperItemHandler.repeat(plr) }

on(ItemOnPlayerEvent::class, InteractionPolicy.UNSPECIFIED_BIF).filter { usedItemId == DeveloperItemHandler.ITEM_ID }.then {
    DeveloperItemHandler.player(plr, targetPlr)
}
on(ItemOnObjectEvent::class, InteractionPolicy.UNSPECIFIED_BIF).filter { usedItemId == DeveloperItemHandler.ITEM_ID }.then {
    DeveloperInspection.objectMenu(plr, gameObject)
}
on(ItemOnNpcEvent::class, InteractionPolicy.UNSPECIFIED_BIF).filter { usedItemId == DeveloperItemHandler.ITEM_ID }.then {
    DeveloperInspection.npcInfo(plr, targetNpc)
}
on(ItemOnGroundItemEvent::class, InteractionPolicy.UNSPECIFIED_BIF).filter { usedItemId == DeveloperItemHandler.ITEM_ID }.then {
    DeveloperInspection.groundInfo(plr, groundItem)
}
on(ItemOnItemEvent::class).filter {
    usedItemId == DeveloperItemHandler.ITEM_ID || targetItemId == DeveloperItemHandler.ITEM_ID
}.then {
    if (DeveloperItemHandler.allowed(plr) && usedItemId == DeveloperItemHandler.ITEM_ID) {
        DeveloperInspection.inventoryItem(plr, targetItemIndex, targetItemId)
    }
}
on(LogoutEvent::class) {
    DeveloperItemHandler.forget(plr)
    if (plr.isEventBot) DeveloperEventMenu.onLogout(plr.asBot())
}
