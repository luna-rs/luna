package game.content.fishingContest

import game.content.fishingContest.FishingContest as Quest
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*

/**
 * The mountain dwarves' invitation, spare pass, and trophy handover.
 *
 * @author lare96
 */
object FishingContestDialogue {
    const val STAIRS = "I was just wondering what was down those stairs?"
    const val WHY = "Why not?"
    const val FRIEND = "If you were my friend I wouldn't mind."
    const val FRIENDS = "Well, let's be friends!"
    const val TRUST = "And how am I meant to do that?"
    const val ACCEPT = "Fortunately I'm alright at fishing!"
    const val REPLACE_PASS = "I need another competition pass."

    fun dwarf(player: Player, id: Int) {
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> player.newDialogue().npc(id, ANGRY, "Hmmph. What do you want?")
                .options(STAIRS, { stairs(it, id) }, "I was just stopping to say hello!", {
                    it.newDialogue().npc(id, NEUTRAL, "Hello then.").open()
                }).open()
            Quest.COMPLETE -> player.newDialogue().npc(id, HAPPY, "Welcome, oh great Fishing Champion!").open()
            Quest.WON -> if (Quest.TROPHY in player.inventory) {
                player.newDialogue().npc(id, HAPPY, "You won! Did you bring the trophy?")
                    .player(HAPPY, "I have it right here!")
                    .npc(id, HAPPY, "You've done us proud. Thank you!")
                    .then(Quest::finish).open()
            } else player.newDialogue().npc(id, CONFUSED, "Bring me the trophy from Hemenster.").open()
            else -> {
                val dialogue = player.newDialogue().npc(id, QUIZZICAL, "Have you won the fishing contest yet?")
                if (!Quest.hasAnywhere(player, Quest.PASS)) {
                    dialogue.options(REPLACE_PASS, { sparePass(it, id) }, "No, I'm still preparing.", {})
                }
                dialogue.open()
            }
        }
    }

    private fun stairs(player: Player, dwarf: Int) {
        player.newDialogue().npc(dwarf, NEUTRAL, "That's the home of the Mountain Dwarves.",
            "It runs all the way under White Wolf Mountain.")
            .options(WHY, { why(it, dwarf) }, "I didn't want to go down anyway.", {},
                "I'm bigger than you. Let me by.", {
                    it.newDialogue().npc(dwarf, ANGRY, "You could try asking nicely.").open()
                }).open()
    }

    private fun why(player: Player, dwarf: Int) {
        player.newDialogue().npc(dwarf, NEUTRAL, "How would you like strangers coming through your home?")
            .options("Is it a shortcut?", {
                it.newDialogue().npc(dwarf, NEUTRAL, "It's easier than taking the wolf-filled passes.").open()
            }, "I hadn't realised it was your home.", {}, FRIEND, {
                it.newDialogue().npc(dwarf, NEUTRAL, "Yes, but I don't even know you.")
                    .options(FRIENDS, { friends(it, dwarf) }, "You're a grumpy little man, aren't you?", {}).open()
            }).open()
    }

    private fun friends(player: Player, dwarf: Int) {
        player.newDialogue().npc(dwarf, NEUTRAL, "I don't make friends easily.",
            "People need to earn my trust first.")
            .options(TRUST, { offer(it, dwarf) }, "You're a grumpy little man, aren't you?", {}).open()
    }

    private fun offer(player: Player, dwarf: Int) {
        player.newDialogue().npc(dwarf, NEUTRAL, "There's a gold trophy we have our eyes on.",
            "It's the prize at the Hemenster fishing competition.")
            .npc(dwarf, SAD, "We have a pass, but dwarves don't make good fishermen.")
            .options(ACCEPT, { Quest.start(it, dwarf) }, "I'm not much of a fisherman either.", {
                it.newDialogue().npc(dwarf, SAD, "Ah, well.").open()
            }).open()
    }

    private fun sparePass(player: Player, dwarf: Int) {
        if (Quest.stage(player) !in Quest.STARTED until Quest.WON || Quest.hasAnywhere(player, Quest.PASS)) return
        val reply = if (player.inventory.add(Quest.PASS)) "Good thing they sent us spares. Here you go."
                    else "Make room for the pass first."
        player.newDialogue().npc(dwarf, NEUTRAL, reply).open()
    }
}