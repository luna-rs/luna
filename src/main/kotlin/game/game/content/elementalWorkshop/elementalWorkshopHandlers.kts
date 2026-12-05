package game.content.elementalWorkshop

import api.predef.*
import game.content.elementalWorkshop.ElementalWorkshop as Quest
import game.content.elementalWorkshop.WorkshopMachinery as Workshop
import game.obj.doors.QuestDoors
import game.skill.smithing.BarType
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }

button(Quest.JOURNAL) { Quest.journal(plr) }
object1(Quest.BOOKCASE) { Quest.searchBookcase(plr) }
item1(Quest.BOOK) { Quest.readBook(plr) }
useItem(Quest.KNIFE).onItem(Quest.BOOK) { Quest.cutBook(plr) }
on(ServerLaunchEvent::class) {
    for (weapon in WeaponDefinition.ALL) {
        if (weapon.typeDef.styles.any { it.bonus == EquipmentBonus.SLASH_ATTACK }) {
            useItem(weapon.id()).onItem(Quest.BOOK) { Quest.cutBook(plr) }
        }
    }
}
for (wall in QuestDoors.workshopWalls.keys) {
    useItem(Quest.KEY).onObject(wall) {
        QuestDoors.cross(plr, gameObject) { Quest.unlockedWall(plr) }
    }
}

for (crate in 3394..3401) {
    object1(crate) { Workshop.searchCrate(plr, crate) }
}
object1(Workshop.RIGHT_VALVE) { Workshop.turnValve(plr, Workshop.RIGHT_OPEN) }
object1(Workshop.LEFT_VALVE) { Workshop.turnValve(plr, Workshop.LEFT_OPEN) }
object1(Workshop.WATER_LEVER) { Workshop.pullWaterLever(plr, gameObject) }
object1(Workshop.AIR_LEVER) { Workshop.pullAirLever(plr, gameObject) }
for (bellows in Workshop.BELLOWS..Workshop.BELLOWS + 1) {
    object1(bellows) { Workshop.fixBellows(plr) }
}
useItem(Workshop.BOWL).onObject(Workshop.TROUGH) { Workshop.fillBowl(plr, usedItemIndex) }
useItem(Workshop.LAVA).onObject(Workshop.TROUGH) { plr.sendMessage("The bowl is already full of lava.") }
useItem(Workshop.LAVA).onObject(Workshop.FURNACE) { Workshop.lightFurnace(plr, usedItemIndex) }
useItem(Workshop.ORE).onObject(Workshop.FURNACE) { Workshop.smelt(plr, usedItemIndex) }
useItem(Workshop.BAR).onObject(Workshop.BENCH) { Workshop.smith(plr, usedItemIndex) }
for (bar in BarType.entries) {
    useItem(bar.id).onObject(Workshop.BENCH) {
        plr.sendMessage("The workbench is not made to work this type of metal.")
    }
}
