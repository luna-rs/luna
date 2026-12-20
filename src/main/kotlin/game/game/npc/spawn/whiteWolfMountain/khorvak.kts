package game.npc.spawn.whiteWolfMountain

import api.predef.*
import io.luna.game.model.mob.dialogue.DialogueUtils
import io.luna.game.model.mob.dialogue.Expression

val KHORVAK = 1842

npc1(KHORVAK) {
    plr.newDialogue()
        .player("Hello there.")
        .npc(KHORVAK, Expression.HAPPY, *DialogueUtils.splitChatLines(
            "Ooooh, heeellooo! Anyshing a bright dwarf like me can help you with?"))
        .player(*DialogueUtils.splitChatLines(
            "The only thing you can help me with is finding the nearest place to get a drink, I think..."))
        .npc(KHORVAK, Expression.CONFUSED, *DialogueUtils.splitChatLines(
            "That ish shimple! Help yourshelf to the dwarvern shtout! I mean dwarfen! I mean..."))
        .npc(KHORVAK, Expression.CONFUSED, "I'm not shure what I mean.")
        .open()
}
