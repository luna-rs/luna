package game.npc.spawn.banditCamp

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.npc1
import game.content.questRewards.QuestRewards
import game.content.quests.Quest
import game.content.quests.QuestGates
import io.luna.game.model.mob.Player

private val EBLIS = 1925
private val ANCIENT_STAFF = 4675
private val PRICE = 80_000

/**
 * Whether this player has bought Eblis's only staff.
 */
private var Player.boughtEblisStaff by Attr.boolean().persist("bought_eblis_staff")

private fun refusal(plr: Player): String? = when {
    !QuestGates.passes(plr, Quest.DESERT_TREASURE) -> "You must complete Desert Treasure before I can sell you my staff."
    plr.boughtEblisStaff -> "I already sold you my only staff."
    else -> null
}

private fun buyStaff(plr: Player) {
    plr.resetDialogues()
    val dialogue = plr.newDialogue()
    val refusal = refusal(plr)
    when {
        refusal != null -> dialogue.npc(EBLIS, refusal).open()
        !QuestRewards.canPay(plr, PRICE) -> dialogue
            .npc(EBLIS, "Stranger... Do not abuse my generosity... I cannot possibly sell it for less than 80,000 gold.")
            .npc(EBLIS, "Come back and see me when you have the necessary funds to buy.")
            .open()
        QuestRewards.give(plr, ANCIENT_STAFF, PRICE) -> {
            plr.boughtEblisStaff = true
            dialogue.npc(EBLIS, "Take care of it, it is the only heirloom from those times I possess, although " +
                "rumour has it many of our ancient warriors were buried with identical weapons so that they could " +
                "continue to fight for my Lord in their deaths.").open()
        }
    }
}

npc1(EBLIS) {
    val dialogue = plr.newDialogue()
    val refusal = refusal(plr)
    if (!game.content.desertTreasure.DesertTreasure.completed(plr)) {
        game.content.desertTreasure.Introduction.mirrors(plr)
    } else if (refusal != null) {
        dialogue.npc(EBLIS, refusal).open()
    } else {
        dialogue.npc(EBLIS, "So have you spoken to my Lord Azzanadra yet?")
            .player("Yes I have.")
            .npc(EBLIS, "And what words did he have for his followers?")
            .player("Er.... He didn't really mention you at all, but he did teach me some cool new magic spells.")
            .npc(EBLIS, "It is understandable perhaps... His poor mind must be addled after all of those years of " +
                "confinement, he would not willingly ignore his followers...")
            .npc(EBLIS, "Anyway, if he has taught you our ancient magics, you may be interested in purchasing an " +
                "ancient heirloom that was passed down to me. My ancestor fought in the ancient battles using the")
            .npc(EBLIS, "magic of our god. This heirloom will help you with the speed of your spell-casting.")
            .npc(EBLIS, "Normally I could not bear to part with such a priceless relic, but for your help in " +
                "freeing my Lord Azzanadra, I will be prepared to sell it to you for a mere 80,000 gold.")
            .npc(EBLIS, "Are you interested?")
            .options("Yes please", { buyStaff(it) }, "No thanks", {
                it.resetDialogues()
                it.newDialogue()
                    .player("No thanks.")
                    .npc(EBLIS, "As you wish. Bear my offer in mind should you ever change your decision, I will remain here.")
                    .open()
            })
            .open()
    }
}
