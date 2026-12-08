package game.content.restlessGhost

import api.predef.*
import game.content.restlessGhost.RestlessGhost as Quest
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.block.Animation

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }
npc1(Quest.AERECK) { RestlessGhostDialogue.aereck(plr) }
npc1(Quest.GHOST) { RestlessGhostDialogue.ghost(plr) }

object1(Quest.COFFIN_CLOSED) {
    if (gameObject.position == Quest.coffin && Entrances.replace(gameObject, Quest.COFFIN_OPEN, 300)) {
        plr.animation(Animation(536))
        plr.playSound(Sound.COFFIN_OPEN)
        plr.sendMessage("You open the coffin.")
        Quest.callGhost(plr)
    }
}
object1(Quest.COFFIN_OPEN) {
    if (gameObject.position == Quest.coffin && Entrances.replace(gameObject, Quest.COFFIN_CLOSED) != null) {
        plr.animation(Animation(535))
        plr.playSound(Sound.COFFIN_CLOSE)
        plr.sendMessage("You close the coffin.")
        Quest.callGhost(plr)
    }
}
object2(Quest.COFFIN_CLOSED) {
    if (gameObject.position == Quest.coffin) plr.sendMessage("Maybe I should open it first.")
}
object2(Quest.COFFIN_OPEN) {
    if (gameObject.position != Quest.coffin) return@object2
    Quest.callGhost(plr)
    plr.sendMessage(when (Quest.stage(plr)) {
        Quest.COMPLETE -> "There's a complete skeleton in here."
        Quest.NOT_STARTED -> "You search the coffin and find some human remains."
        else -> "There's a skeleton without a skull in here."
    })
}
useItem(Quest.SKULL).onObject(Quest.COFFIN_CLOSED) {
    if (gameObject.position == Quest.coffin && Quest.stage(plr) == Quest.TOOK_SKULL) {
        plr.sendMessage("Maybe I should open it first.")
    }
}
useItem(Quest.SKULL).onObject(Quest.COFFIN_OPEN) {
    if (gameObject.position == Quest.coffin) Quest.finish(plr, usedItemIndex)
}
useItem(Quest.SKULL).onNpc(Quest.GHOST) {
    plr.sendMessage("You can't give it to him. It goes right through him.")
}
