package game.content.clockTower

import api.predef.*
import game.content.clockTower.ClockTower.Cog
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { ClockTower.refresh(plr) }
button(ClockTower.JOURNAL_BUTTON) { ClockTower.journal(plr) }

for (cog in Cog.entries) {
    for (id in 25..32) useItem(cog.item).onObject(id) {
        ClockTower.useCog(plr, cog, gameObject.id, gameObject.position, usedItemIndex)
    }
}
useItem(ClockTower.WATER).onGroundItem(Cog.BLACK.item, InteractionPolicy.GROUND_ITEM_PICKUP_BIF) {
    if (groundItem.position == Cog.BLACK.ground && groundItem.isGlobal) ClockTower.coolCog(plr, usedItemIndex)
}
useItem(ClockTowerDungeon.RAT_POISON).onObject(ClockTowerDungeon.TROUGH) {
    if (gameObject.position == ClockTowerDungeon.trough) ClockTowerDungeon.poison(plr, usedItemIndex)
}

for (id in ClockTowerDungeon.WORKING_LEVER..ClockTowerDungeon.DUMMY_LEVER_PULLED) {
    object1(id) { ClockTowerDungeon.pull(plr, gameObject) }
}
object1(ClockTowerDungeon.SECRET_WALL) { ClockTowerDungeon.pushWall(plr, gameObject) }
