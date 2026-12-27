package game.content.fightArena

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import game.content.fightArena.FightArena as Quest
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
on(LogoutEvent::class) { ArenaFights.clear(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
npc1(Quest.BARMAN) { ArenaSupplies.barman(plr, targetNpc) }
npc1(Quest.GUARD) { ArenaSupplies.guard(plr, targetNpc) }
object1(Quest.CHEST) {
    if (gameObject.position == ArenaSupplies.chest) Entrances.replace(gameObject, Quest.OPEN_CHEST, 50)
}
object1(Quest.OPEN_CHEST) {
    if (gameObject.position == ArenaSupplies.chest) ArenaSupplies.search(plr)
}
object2(Quest.OPEN_CHEST) {
    if (gameObject.position == ArenaSupplies.chest) Entrances.replace(gameObject, Quest.CHEST)
}
useItem(Quest.KEYS).onObject(Quest.CELL) {
    ArenaSupplies.unlock(plr, gameObject, usedItemIndex)
}
useItem(Quest.KEYS).onObject(79) {
    plr.sendMessage("Jeremy isn't in this cell.")
}
npc1(Quest.LADY) { ArenaDialogue.lady(plr, targetNpc) }
npc1(Quest.JEREMY) { ArenaDialogue.jeremy(plr, targetNpc) }
npc1(Quest.SON) { ArenaDialogue.jeremy(plr, targetNpc) }
npc1(Quest.HENGRAD) { ArenaDialogue.hengrad(plr, targetNpc) }
npc1(Quest.GENERAL) { ArenaDialogue.general(plr, targetNpc) }
npc1(Quest.JUSTIN) {
    plr.newDialogue().npc(Quest.JUSTIN, when (Quest.stage(plr)) {
        Quest.RESCUED -> "Help! Get this ogre away from me!"
        in Quest.OGRE_DEAD until Quest.FREE -> "Thank you for saving my life. Please take care of Jeremy!"
        else -> "My family and I belong together."
    }).then { ArenaFights.resume(it) }.open()
}
for (id in listOf(Quest.OGRE, Quest.SCORPION, Quest.BOUNCER, Quest.GENERAL)) {
    DeathHookHandler.addNpcHook(id) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
        death { ArenaFights.defeated(victim, source) }
    }
}

/**
 * The east entrance tile is blocked from the corridor. Use the walkable landing just south of it.
 */
object1(82) {
    val doorway = gameObject.position
    val inside = doorway.translate(-1, 0)
    val outside = doorway.translate(0, -1)
    val target = if (plr.x < doorway.x) outside else inside
    if (plr.position.isWithinDistance(doorway, 2)) Entrances.travel(plr, target)
}
