package game.content.tearsOfGuthix

import api.predef.*
import api.predef.ext.*
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

TearsOfGuthix.initialize()

on(ServerLaunchEvent::class) { world.schedule(1) { TearsOfGuthix.tick() } }

on(LoginEvent::class) {
    TearsOfGuthix.login(plr)
    TearsQuest.refresh(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { TearsQuest.refresh(plr) }
button(TearsQuest.JOURNAL_BUTTON) { TearsQuest.journal(plr) }

useItem(TearsQuest.LANTERN).onNpc(TearsQuest.CREATURE, { _, _ ->
    InteractionPolicy(InteractionType.DISTANCE, TearsQuest.REACH)
}) { TearsQuest.cross(plr, targetNpc) }

for (rock in TearsQuest.ROCKS) {
    object1(rock) { TearsQuest.mine(plr) }
    object2(rock) { plr.sendMessage("A blue stone glints beneath the surface.") }
}

useItem(TearsQuest.CHISEL).onItem(TearsQuest.STONE) {
    TearsQuest.carve(plr, if (usedItemId == TearsQuest.STONE) usedItemIndex else targetItemIndex)
}

object1(TearsOfGuthix.JUNA) { Juna.talk(plr) }

object1(TearsOfGuthix.WEEPING_WALL) { TearsOfGuthix.collect(plr, gameObject.position) }
