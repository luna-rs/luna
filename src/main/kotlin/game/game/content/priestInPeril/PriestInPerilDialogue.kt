package game.content.priestInPeril

import game.content.priestInPeril.PriestInPeril as Quest
import io.luna.game.model.mob.Player

/**
 * The conversations with Roald, the impostors and Drezel as the story progresses.
 *
 * @author lare96
 */
object PriestInPerilDialogue {
    const val ACCEPT = "Sure."
    const val REPORT = "The men at the temple asked me to kill the dog in the crypt, so I did."
    const val SENT_BY_ROALD = "Roald sent me to check on Drezel."
    const val KNOCK = "You knock at the door. A voice asks who you are and what you want."
    const val DOG_REQUEST = "The voice asks whether you would do it a favour."
    const val HEAR_STORY = "Tell me anyway."
    const val HELP_DREZEL = "Yes."

    fun roald(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            0 -> dialogue.npc(Quest.ROALD, "It has been days since I heard from Drezel. He tends the temple east of Varrock, on the River Salve.",
                    "Would you go and make sure nothing has happened to him?")
                .options(ACCEPT, { Quest.advance(it, 0, Quest.STARTED) }, "No, that sounds boring.", {})
            Quest.STARTED -> dialogue.npc(Quest.ROALD, "Drezel's temple stands east of here, south of the cliffs by the source of the Salve.")
            Quest.AGREED -> dialogue.npc(Quest.ROALD, "I expect you to offer Drezel your full assistance.")
            Quest.DOG_KILLED -> dialogue.npc(Quest.ROALD, "Have you heard from Drezel?")
                .player(REPORT)
                .npc(Quest.ROALD, "You did what? That dog guarded the route to Morytania!",
                    "Someone has tricked you. Get back to the temple and find out what happened to Drezel!")
                .then { Quest.advance(it, Quest.DOG_KILLED, Quest.RETURN_TO_TEMPLE) }
            in Quest.RETURN_TO_TEMPLE until Quest.COMPLETE ->
                dialogue.npc(Quest.ROALD, "Make sure the border is safe and help Drezel put things right.")
            else -> dialogue.npc(Quest.ROALD, "Thank you for securing Misthalin's border.")
        }
        dialogue.open()
    }

    fun knock(player: Player) {
        val dialogue = player.newDialogue().text(KNOCK)
        when (Quest.stage(player)) {
            Quest.STARTED -> dialogue.options(SENT_BY_ROALD, {
                it.newDialogue().text("After some whispering, someone claims to be Drezel.").text(DOG_REQUEST)
                    .options(ACCEPT, { player ->
                        if (Quest.advance(player, Quest.STARTED, Quest.AGREED)) {
                            player.sendMessage("The voice asks you to kill the dog in the mausoleum below.")
                        }
                    }, "Nope.", {}).open()
            }, "I just moved in next door.", { it.sendMessage("The voice tells you to go away.") },
                "Is this place of historic interest?", { it.sendMessage("The voice tells you to go away.") },
                "The council sent me to check your pipes.", { it.sendMessage("The voice tells you to go away.") })
            Quest.AGREED -> dialogue.text("The voice reminds you about the dog in the mausoleum.")
            Quest.DOG_KILLED -> dialogue.text("The voice laughs and tells you to report your success to the king.")
            else -> dialogue.text("The voice tells you to go away.")
        }
        dialogue.open()
    }

    fun cell(player: Player) {
        val id = Quest.TRAPPED_DREZEL
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.RETURN_TO_TEMPLE -> dialogue.npc(id, "I'm Drezel. Zamorakians have imprisoned me. If they foul the Salve, Misthalin will be defenceless.")
                .options(HEAR_STORY, {
                    it.newDialogue().npc(id, "Seven warrior priests died defending this pass. In their memory, Saradomin blessed the river.",
                        "The monks mean to undo that blessing. Will you help me stop them?")
                        .options(HELP_DREZEL, { player ->
                            if (Quest.advance(player, Quest.RETURN_TO_TEMPLE, Quest.FIND_KEY)) {
                                player.newDialogue().npc(id, "Find the cell key. There is a vampire in the coffin that will wake if I go near it.").open()
                            }
                        }, "No.", {}).open()
                }, "You're right, we don't have time.", {})
            Quest.FIND_KEY -> dialogue.npc(id, "The monks couldn't have taken my key far. Try the temple and the monuments below.")
            Quest.UNLOCKED -> {
                val water = player.inventory.computeIndexForId(Quest.MURKY_WATER)
                if (water >= 0) {
                    dialogue.npc(id, "I can bless that water from the Salve. Pour it over the coffin to keep the vampire inside.")
                        .then { Quest.blessWater(it, water) }
                } else dialogue.npc(id, "Get water from the Salve in the mausoleum well. I can bless it to seal the vampire inside its coffin.")
            }
            Quest.COFFIN_SEALED -> dialogue.npc(id, "I am free at last! Meet me by the monuments downstairs. I need to see what damage they have done.")
                .then { Quest.advance(it, Quest.COFFIN_SEALED, Quest.MEET_DREZEL) }
            in Quest.MEET_DREZEL..Quest.WARNED -> dialogue.npc(id, "Meet me downstairs in the mausoleum.")
            else -> dialogue.npc(id, "Who are you? Have you come to help?")
        }
        dialogue.open()
    }

    fun mausoleum(player: Player) {
        val dialogue = player.newDialogue()
        when (val stage = Quest.stage(player)) {
            Quest.MEET_DREZEL -> dialogue.npc(Quest.DREZEL, "The Zamorakians poisoned the source of the Salve. My barrier won't hold an attack for long.",
                    "Rune essence absorbs magic. Bring me fifty pieces and I can use it to cleanse the well.")
                .then {
                    if (Quest.advance(it, Quest.MEET_DREZEL, Quest.ESSENCE_START)) Quest.handInEssence(it)
                }
            in Quest.ESSENCE_START until Quest.COMPLETE -> {
                if (Quest.ESSENCE in player.inventory) {
                    dialogue.npc(Quest.DREZEL, "You brought some rune essence. Quickly, give it to me!")
                        .then(Quest::handInEssence)
                } else dialogue.npc(Quest.DREZEL, "I still need ${Quest.COMPLETE - stage} pieces of unnoted rune essence.")
            }
            Quest.COMPLETE -> dialogue.npc(Quest.DREZEL, "The Salve is restored. Be careful in Morytania. Canifis is home to werewolves.",
                    "If you need to fight one, wield Wolfbane to keep it from taking its wolf form.")
                .then { Quest.advance(it, Quest.COMPLETE, Quest.WARNED) }
            Quest.WARNED -> {
                if (!Quest.owns(player, Quest.WOLFBANE)) {
                    dialogue.npc(Quest.DREZEL, "You lost Wolfbane? It washed up on the banks of the Salve.",
                        "Take it back, and please be careful with it. It's a family heirloom.")
                        .then(Quest::replaceWolfbane)
                } else dialogue.npc(Quest.DREZEL, "May Saradomin watch over you in Morytania.")
            }
            else -> dialogue.npc(Quest.DREZEL, "Saradomin watch over you, traveller.")
        }
        dialogue.open()
    }
}
