package game.content.knightsSword

import api.predef.*
import api.predef.ext.*
import game.content.knightsSword.KnightsSword as Quest
import game.content.questRewards.QuestRewards.owns
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

npc1(Quest.THURGO) { KnightsSwordDialogue.thurgo(plr) }

npc1(Quest.VYVIN) {
    plr.newDialogue().npc(Quest.VYVIN, "Greetings, traveller.")
        .options("Do you have anything to trade?", {
            it.newDialogue().npc(Quest.VYVIN, "No, I'm sorry.").open()
        }, "Why are there so many knights in this city?", {
            it.newDialogue().npc(Quest.VYVIN, "We are the White Knights of Falador.",
                "We help King Vallance rule the kingdom.").open()
        }, "Can I distract you for a minute?", {
            it.newDialogue().npc(Quest.VYVIN, "I'm not sure what you're asking.",
                "Do you want to join the White Knights?")
                .player("I'm just trying to distract you.")
                .npc(Quest.VYVIN, "You're a very odd traveller.").open()
        }).open()
}

object1(Quest.CLOSED_CUPBOARD) {
    if (gameObject.position == Quest.cupboard && Entrances.replace(gameObject, Quest.OPEN_CUPBOARD, 300)) {
        plr.playSound(Sound.CUPBOARD_OPEN)
    }
}

object1(Quest.OPEN_CUPBOARD) {
    if (gameObject.position != Quest.cupboard) return@object1
    val vyvin = Quest.watcher(plr)
    when {
        Quest.stage(plr) < Quest.SEEK_PORTRAIT -> plr.sendMessage("You find nothing of interest in the cupboard.")
        vyvin != null -> plr.newDialogue().npc(Quest.VYVIN, "Stay out of my cupboard!").open()
        owns(plr, Quest.PORTRAIT) -> plr.sendMessage("You find nothing else of interest in the cupboard.")
        plr.inventory.add(Quest.PORTRAIT) -> plr.sendMessage("You find a small portrait and take it.")
        else -> plr.sendMessage("You need room to take the portrait.")
    }
}

object2(Quest.OPEN_CUPBOARD) {
    if (gameObject.position == Quest.cupboard && Entrances.replace(gameObject, Quest.CLOSED_CUPBOARD) != null) {
        plr.playSound(Sound.CUPBOARD_CLOSE)
    }
}

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }
