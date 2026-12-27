package game.content.tearsOfGuthix

import api.predef.*
import api.predef.ext.*
import game.content.tearsOfGuthix.TearsOfGuthix.JUNA_HEAD
import game.content.tearsOfGuthix.TearsOfGuthix.junaStoriesHeard
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * What Juna says: the story she asks for before she lets a player into the cave, and the three she tells herself.
 *
 * @author TheLining
 */
object Juna {

    const val ACCEPT_STORY = "Okay..."
    const val STORY_SUMMARY = "You tell Juna some stories of your adventures."

    /**
     * Talking to Juna, from outside the cave or from inside it.
     */
    fun talk(plr: Player) {
        val session = TearsOfGuthix.session(plr)
        if (session != null) {
            plr.newDialogue()
                .npc(JUNA_HEAD, "I will not permit you to be in the cave for long. Collect as many tears as you can.")
                .options("Okay.", { it.newDialogue().player("Okay.").open() },
                    "I want to get out now.", {
                        it.newDialogue().player("I want to get out now.").then { p ->
                            TearsOfGuthix.session(p)?.let { now -> TearsOfGuthix.leave(p, now) }
                        }.open()
                    })
                .open()
            return
        }
        if (!TearsQuest.finished(plr)) {
            quest(plr)
            return
        }
        plr.newDialogue()
            .npc(JUNA_HEAD, "Tell me... a story...")
            .options(ACCEPT_STORY, ::tellStory,
                "You tell me a story.", ::askForStory,
                "Not now.", { it.newDialogue().player("Not now.").open() })
            .open()
    }

    const val OFFER = "I have a story for you."
    const val RETURN_BOWL = "I made your stone bowl."
    const val QUEST_SUMMARY = "You tell Juna about a journey you have made."

    private fun quest(plr: Player) {
        val choices = ArrayList<DialogueOption>()
        val dialogue = plr.newDialogue()
        when {
            TearsQuest.stage(plr) == 0 -> {
                dialogue.npc(JUNA_HEAD, "I keep watch over the tears of Guthix. What tales have you brought me?")
                choices += DialogueOption(OFFER) { p ->
                    if (!TearsQuest.qualified(p)) {
                        p.newDialogue().npc(JUNA_HEAD, "You have more to learn before you can collect the tears.")
                            .text("You need 43 quest points, 49 Firemaking, 20 Mining and 20 Crafting.").open()
                    } else {
                        val story = p.newDialogue().text(QUEST_SUMMARY)
                        AdventureStories.pick(p)?.let {
                            story.player(it.told(p))
                            it.reply?.let { reply -> story.npc(JUNA_HEAD, reply) }
                        }
                        story.npc(JUNA_HEAD, "A fine tale. I shall let you gather the tears, if you can make a bowl " +
                            "from the blue stone across the chasm.")
                            .npc(JUNA_HEAD, "Bring it back to me. I will keep it safe between your visits.")
                            .then(TearsQuest::start).open()
                    }
                }
            }
            TearsOfGuthix.BOWL in plr.inventory -> {
                dialogue.npc(JUNA_HEAD, "Have you brought me a bowl?")
                choices += DialogueOption(RETURN_BOWL) {
                    it.newDialogue().npc(JUNA_HEAD, "This will hold the tears. I will guard it for you. " +
                        "When you are ready, tell me another story.").then(TearsQuest::finish).open()
                }
            }
            else -> dialogue.npc(JUNA_HEAD, "Mine the blue stone on the south side of the chasm. " +
                "Use a chisel to carve it into a bowl, then bring it here.")
        }
        choices += DialogueOption("How do I cross the chasm?") {
            it.newDialogue().npc(JUNA_HEAD, "Shine a lit sapphire lantern at a light creature. " +
                "It will carry you across and back.").open()
        }
        choices += DialogueOption("What are the Tears of Guthix?") { tearsOfGuthix(it.newDialogue()).open() }
        if (TearsOfGuthix.mayPlay(plr)) choices += DialogueOption(ACCEPT_STORY, ::tellStory)
        choices += DialogueOption("Not now.") { it.newDialogue().player("Not now.").open() }
        dialogue.options(choices).open()
    }

    /**
     * The player tells Juna of their adventures, and she lets them in if a week has passed and they have new ones.
     */
    private fun tellStory(plr: Player) {
        val dialogue = plr.newDialogue().player(ACCEPT_STORY)
        if (TearsOfGuthix.handsFull(plr)) {
            dialogue.npc(JUNA_HEAD, "Perhaps you should empty your hands before you begin.").open()
            return
        }
        dialogue.text(STORY_SUMMARY)
        AdventureStories.pick(plr)?.let { story ->
            dialogue.player(story.told(plr))
            story.reply?.let { dialogue.npc(JUNA_HEAD, it) }
        }
        val days = TearsOfGuthix.daysToWait(plr)
        when {
            !TearsOfGuthix.hasNewAdventures(plr) -> dialogue
                .npc(JUNA_HEAD, "Your story has entertained me. But it is a poor sort of adventurer who only tells " +
                    "stories of the past and does not find new stories to tell. I will not let you into the cave " +
                    "again until you have had more adventures!")
                .text("You cannot enter the cave again until you have gained either one quest point or " +
                    "${TearsOfGuthix.experienceToGain(plr)} total XP.")
            days > 0 -> dialogue.npc(JUNA_HEAD, "It has not been long since your last visit. Come back " +
                "${if (days == 1) "tomorrow" else "in $days days"}.")
            else -> dialogue
                .npc(JUNA_HEAD, "Your stories have entertained me. I will let you into the cave for a short time.")
                .npc(JUNA_HEAD, "Collect as much as you can from the blue streams. If you let in water from the " +
                    "green streams, it will take away from the blue. For Guthix is god of balance, and balance " +
                    "lies in the juxtaposition of opposites.")
                .then(TearsOfGuthix::enter)
        }
        dialogue.open()
    }

    /**
     * Juna tells a story of her own: a new one the first three times, then whichever the player asks for.
     */
    private fun askForStory(plr: Player) {
        val dialogue = plr.newDialogue().player("You tell me a story.")
        val heard = plr.junaStoriesHeard
        if (heard == 0) {
            plr.junaStoriesHeard = 1
            tearsOfGuthix(dialogue).open()
            return
        }
        val again = ArrayList<DialogueOption>()
        again += DialogueOption("Tell me about the Tears of Guthix") { p ->
            tearsOfGuthix(p.newDialogue().player("Tell me about the Tears of Guthix.")).open()
        }
        if (heard >= 2) {
            again += DialogueOption("Tell me about the light-creatures") { p ->
                lightCreatures(p.newDialogue().player("Tell me about the light-creatures.")).open()
            }
        }
        again += when (heard) {
            1 -> DialogueOption("Tell me a new story.") { p ->
                p.junaStoriesHeard = 2
                lightCreatures(p.newDialogue().npc(JUNA_HEAD, "I will tell you the story of the light-creatures."))
                    .open()
            }
            2 -> DialogueOption("Tell me a new story.") { p ->
                p.junaStoriesHeard = 3
                caveGoblins(p.newDialogue()).open()
            }
            else -> DialogueOption("Tell me about the Cave Goblins") { p ->
                caveGoblins(p.newDialogue().player("Tell me about the Cave Goblins.")).open()
            }
        }
        dialogue.options(again).open()
    }

    private fun tearsOfGuthix(dialogue: DialogueQueueBuilder): DialogueQueueBuilder = dialogue
        .npc(JUNA_HEAD, "The Third Age of the world was a time of great conflict, of destruction never seen before " +
            "or since, when all the gods save Guthix warred for control.")
        .npc(JUNA_HEAD, "The colossal Wyrms, of whom today's dragons are a pale reflection, turned all the sky to " +
            "fire, while on the ground armies of foot soldiers, goblins and trolls and humans, filled the valleys " +
            "and plains with blood.")
        .npc(JUNA_HEAD, "In time the noise of the conflict woke Guthix from His deep slumber, and He rose and stood " +
            "in the centre of the battlefield so that the splendour of His wrath filled the world, and He called " +
            "for the conflict to cease!")
        .npc(JUNA_HEAD, "Silence fell, for the gods knew that none could challenge the power of the mighty Guthix " +
            "-- for His power is that of nature itself, to which all other things are subject, in the end.")
        .npc(JUNA_HEAD, "Guthix reclaimed that which had been stolen from Him, and went back underground to return " +
            "to His sleep and continue to draw the world's power into Himself.")
        .npc(JUNA_HEAD, "But on His way into the depths of the earth He sat and rested in this cave; and, thinking " +
            "of the battle-scarred desert that now stretched from one side of His world to the other, He wept.")
        .npc(JUNA_HEAD, "And so great was His sorrow, and so great was His life-giving power, that the rocks " +
            "themselves began to weep with Him.")
        .npc(JUNA_HEAD, "Later, Guthix noticed that the rocks continued to weep, and that their tears were infused " +
            "with a small part of His power.")
        .npc(JUNA_HEAD, "So He set me, His servant, to guard the cave, and He entrusted to me the task of judging " +
            "who was and was not worthy to access the tears.")

    private fun lightCreatures(dialogue: DialogueQueueBuilder): DialogueQueueBuilder = dialogue
        .npc(JUNA_HEAD, "Myriad and beautiful were the creatures and civilizations of the early ages of the world. " +
            "Gielinor was a work of art, shaped lovingly over the millennia by the creative mind of Guthix.")
        .npc(JUNA_HEAD, "Only the sturdiest races survived the Godwars, and even then only by abandoning their high " +
            "culture and gearing their societies towards war. Of the more delicate races there is now no trace, " +
            "and almost no memory.")
        .npc(JUNA_HEAD, "One such race had bodies as fragile as snowflakes, yet they built crystal cities that " +
            "stood for a thousand years.")
        .npc(JUNA_HEAD, "The wind would whisper through the spires and fill them with sweet harmonies, and the " +
            "rising sun would shine through the precious gems that studded the towers and create inter plays of " +
            "light as if rainbows were dancing.")
        .npc(JUNA_HEAD, "Indeed, so marvellous was this light-show at its height that the patterns of light " +
            "themselves became alive, and great flocks of luminous creatures rode along the gem-cast beams, each " +
            "drawn to its own colour.")
        .npc(JUNA_HEAD, "The creatures you see floating in this chasm are the last sorry remnants of that age. I do " +
            "not know how they made their way here and survived to this time, but I am grateful for their company.")

    private fun caveGoblins(dialogue: DialogueQueueBuilder): DialogueQueueBuilder = dialogue
        .npc(JUNA_HEAD, "Not long after the start of my vigil a party of goblins happened on my cave. These were " +
            "the ugly brutes of the gods' armies, but their armour bore a faded patch where the symbol of a god " +
            "had been removed.")
        .npc(JUNA_HEAD, "They looked around hesitantly, squinting in the light of crude torches, but as soon as " +
            "they saw me they raised their spears and charged.")
        .npc(JUNA_HEAD, "No one may access the Tears of Guthix by force. I sent them tumbling into the chasm.")
        .npc(JUNA_HEAD, "Two hundred years later another goblin found me. This one was unarmed, and although she " +
            "was very wary I succeeded in engaging her in conversation.")
        .npc(JUNA_HEAD, "Since then I have had many more visits from the descendants of those lost warriors, and " +
            "over the centuries I have seen them change.")
        .npc(JUNA_HEAD, "They have become timid rather than aggressive, and I have seen the light of intelligence " +
            "grow in their bulging eyes.")
        .npc(JUNA_HEAD, "Their stories are repetitive and grim, of scraping a living out of the harsh rock and " +
            "through ingenuity and toil shaping it into a home.")
        .npc(JUNA_HEAD, "I have followed the progress of their race, but their individual stories hold little " +
            "interest for me.")
}
