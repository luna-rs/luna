// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.restlessGhost

import game.content.questRewards.QuestRewards
import game.content.restlessGhost.RestlessGhost as Quest
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression

/**
 * The church introduction, Urhney's advice and the ghost's request.
 *
 * @author lare96
 */
object RestlessGhostDialogue {
    const val ASK_FOR_QUEST = "I'm looking for a quest!"
    const val REFERRED = "Father Aereck sent me to talk to you."
    const val HAUNTED = "He's got a ghost haunting his graveyard."
    const val LOST_AMULET = "I've lost the amulet."
    const val ASK_PROBLEM = "What's the problem then?"
    const val UNDERSTAND = "Yep, now tell me what the problem is."
    private const val GREET_GHOST = "Hello ghost, how are you?"

    internal fun aereck(player: Player) {
        val stage = Quest.stage(player)
        if (stage in Quest.STARTED..Quest.TOOK_SKULL) {
            val advice = when (stage) {
                Quest.STARTED -> "Go around the back of the castle and through the wood to the west to reach the swamp."
                Quest.SPOKE_TO_URHNEY -> "I always wondered what that amulet was. Tell me when you get rid of the ghost!"
                Quest.SPOKE_TO_GHOST -> "A missing skull? That would explain it. I haven't seen any skulls, though."
                else -> if (player.inventory.contains(Quest.SKULL)) "Put it in the ghost's coffin and see what happens!"
                        else "Don't worry, I'm sure you'll find the skull again."
            }
            player.newDialogue().npc(Quest.AERECK, "Have you got rid of the ghost yet?")
                .npc(Quest.AERECK, advice).open()
            return
        }
        player.newDialogue().npc(Quest.AERECK, Expression.HAPPY, "Welcome to the church of holy Saradomin.")
            .options("Who's Saradomin?", {
                it.newDialogue().npc(Quest.AERECK, "Surely you've heard of Saradomin?",
                    "He brings goodness and purity into this world.").open()
            }, "Nice place you've got here.", {
                it.newDialogue().npc(Quest.AERECK, "It is, isn't it? It was built over 230 years ago.").open()
            }, ASK_FOR_QUEST, { start(it) }).open()
    }

    private fun start(player: Player) {
        if (Quest.stage(player) == Quest.COMPLETE) {
            player.newDialogue().npc(Quest.AERECK, "Sorry, I only had the one quest.").open()
            return
        }
        player.newDialogue().npc(Quest.AERECK, "That's lucky, I need someone to do a quest for me.")
            .npc(Quest.AERECK, "There is a ghost in the church graveyard. I would like you to get rid of it.")
            .npc(Quest.AERECK, "My friend Father Urhney is an expert on ghosts.",
                "He lives in a shack in the swamp south of here.", "Tell him that I sent you.")
            .then { Quest.advance(it, Quest.NOT_STARTED) }.open()
    }

    internal fun urhneyReferral(player: Player) {
        player.newDialogue().npc(Quest.URHNEY, Expression.ANGRY,
            "I suppose I'd better talk to you then.", "What problems has he got himself into this time?")
            .options(HAUNTED, { urhneyAdvice(it) }, "You mean he gets himself into lots of problems?", {
                it.newDialogue().npc(Quest.URHNEY, "When we were trainee priests, he kept getting stuck up bell ropes.")
                    .npc(Quest.URHNEY, "Anyway, what's his problem this time?")
                    .then { p -> urhneyAdvice(p) }.open()
            }).open()
    }

    private fun urhneyAdvice(player: Player) {
        player.newDialogue().npc(Quest.URHNEY, Expression.ANGRY,
            "Oh, the silly fool. I leave town for just five months,", "and ALREADY he can't manage.")
            .npc(Quest.URHNEY, "I vowed to stay here for two years of prayer and meditation,",
                "so I can't go back and exorcise it myself.")
            .npc(Quest.URHNEY, "It is an Amulet of Ghostspeak.", "Wear it to speak to the ghost.")
            .npc(Quest.URHNEY, "A ghost may have left an important task unfinished.",
                "Find out what that task is and you may be able to help.")
            .then {
                if (Quest.stage(it) != Quest.STARTED) return@then
                if (!QuestRewards.owns(it, Quest.AMULET)) {
                    if (!QuestRewards.give(it, Quest.AMULET)) return@then
                    it.sendMessage("Father Urhney hands you an amulet.")
                }
                Quest.advance(it, Quest.STARTED)
            }.open()
    }

    internal fun ghost(player: Player) {
        val stage = Quest.stage(player)
        if (stage == Quest.COMPLETE) {
            player.sendMessage("The ghost doesn't appear interested in talking.")
            return
        }
        if (player.equipment[Equipment.AMULET]?.id != Quest.AMULET) {
            player.newDialogue().player(GREET_GHOST).npc(Quest.GHOST, "Wooo wooo wooooo!")
                .options("Sorry. I don't speak ghost.", {
                    it.newDialogue().npc(Quest.GHOST, "Woo woo?").player("Nope, still don't understand you.").open()
                }, "Ooh... THAT'S interesting.", {
                    it.newDialogue().npc(Quest.GHOST, "Woo wooo. Woooooooooooooooooo!").open()
                }, "Any hints where I can find some treasure?", {
                    it.newDialogue().npc(Quest.GHOST, "Wooooooo woo! Wooooo woo wooooo!").open()
                }).open()
            return
        }
        if (stage < Quest.SPOKE_TO_URHNEY) {
            player.newDialogue().player(GREET_GHOST).open()
            return
        }
        val dialogue = player.newDialogue().npc(Quest.GHOST, if (stage == Quest.SPOKE_TO_URHNEY)
            "Not very good actually." else "How are you doing finding my skull?")
        when (stage) {
            Quest.SPOKE_TO_URHNEY -> dialogue.player(ASK_PROBLEM)
                .npc(Quest.GHOST, "Did you just understand what I said?")
                .options(UNDERSTAND, { explainSkull(it) }, "No, you sound like you're speaking nonsense to me.", {
                    it.newDialogue().npc(Quest.GHOST, "Hang on a second... you CAN understand me!")
                        .options("No I can't.", { p -> dismiss(p) }, "Yep, clever aren't I?", { p -> offerHelp(p) }).open()
                }, "Wow, this amulet works!", { offerHelp(it) })
            Quest.SPOKE_TO_GHOST -> dialogue.npc(Quest.GHOST, "Keep looking in the tower south-west of here.")
            Quest.TOOK_SKULL -> if (player.inventory.contains(Quest.SKULL)) {
                dialogue.npc(Quest.GHOST, "Hurrah! Put it in my coffin and I will be free!")
            } else {
                dialogue.npc(Quest.GHOST, "It should still be in the tower south-west of here.")
            }
        }
        dialogue.open()
    }

    private fun offerHelp(player: Player) {
        player.newDialogue().npc(Quest.GHOST, "I don't like being a ghost. Do you think you could help me?")
            .options("Yes, ok. Do you know why you're a ghost?", { explainSkull(it) },
                "No, you're scary!", { dismiss(it) }).open()
    }

    private fun dismiss(player: Player) {
        player.newDialogue().npc(Quest.GHOST, "Great. The first person I can speak to in ages...",
            "And this is what I get.").open()
    }

    private fun explainSkull(player: Player) {
        player.newDialogue().npc(Quest.GHOST, "I think a warlock stole my skull.",
            "Look in the coffin and you'll see my body without its head.")
            .npc(Quest.GHOST, "I think the warlock lives in the tower by the sea, south-west of here.")
            .npc(Quest.GHOST, "If you bring back the skull, perhaps I can finally rest.")
            .then {
                if (it.equipment[Equipment.AMULET]?.id == Quest.AMULET) Quest.advance(it, Quest.SPOKE_TO_URHNEY)
            }.open()
    }
}
