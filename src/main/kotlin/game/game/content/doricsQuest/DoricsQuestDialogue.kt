// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.doricsQuest

import game.content.doricsQuest.DoricsQuest.DORIC
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*

/**
 * Doric's native Talk-to branches, adapted from Lost City revision 377.
 *
 * @author lare96
 */
object DoricsQuestDialogue {
    const val ANVILS = "I wanted to use your anvils."
    const val ACCEPT = "Yes, I will get you materials."
    const val HAVE_MATERIALS = "I have everything you need!"
    private const val DECLINE = "No, hitting rocks is for the boring people, sorry."
    private const val RUDE = "Mind your own business, shortstuff!"
    private const val LANDSCAPE = "I was just checking out the landscape."
    private const val CRAFT = "What do you make here?"

    fun talk(player: Player) {
        when (DoricsQuest.stage(player)) {
            DoricsQuest.NOT_STARTED -> player.newDialogue()
                .npc(DORIC, QUIZZICAL, "Hello traveller, what brings you to my humble smithy?")
                .options(ANVILS, ::offer, RUDE, ::rude, LANDSCAPE, ::landscape, CRAFT, ::craft).open()
            DoricsQuest.COMPLETE -> player.newDialogue()
                .npc(DORIC, NEUTRAL, "Hello traveller, how is your metalworking coming along?")
                .player(NEUTRAL, "Not too bad, thanks Doric.")
                .npc(DORIC, HAPPY, "Good, the love of metal is a thing close to my heart.").open()
            else -> handIn(player)
        }
    }

    private fun offer(player: Player) {
        player.newDialogue().player(NEUTRAL, ANVILS)
            .npc(DORIC, NEUTRAL, "Go right ahead. I make amulets here, and I'm running low on materials.")
            .npc(DORIC, QUIZZICAL, "Would you be willing to fetch some for me?")
            .options(ACCEPT, ::accept, DECLINE, ::decline).open()
    }

    private fun accept(player: Player) {
        DoricsQuest.start(player)
        player.newDialogue().player(HAPPY, ACCEPT)
            .npc(DORIC, NEUTRAL, "Clay is what I use more than anything. I make casts.")
            .npc(DORIC, NEUTRAL, "Could you get me 6 clay, 4 copper ore and 2 iron ore? I could pay you a little.")
            .npc(DORIC, HAPPY, "Bring them here when you have them.").open()
    }

    private fun decline(player: Player) {
        player.newDialogue().player(BORED, DECLINE)
            .npc(DORIC, CONFUSED, "That is your choice. Nice to meet you anyway.").open()
    }

    private fun rude(player: Player) {
        player.newDialogue().player(ANGRY, RUDE)
            .npc(DORIC, ANGRY, "How nice to meet someone with such pleasant manners.")
            .npc(DORIC, ANGRY, "Do come again when you need to shout at someone smaller than you!").open()
    }

    private fun landscape(player: Player) {
        player.newDialogue().player(NEUTRAL, LANDSCAPE)
            .npc(DORIC, HAPPY, "We have a fine town here, it suits us very well.")
            .npc(DORIC, HAPPY, "Please enjoy your travels, and do visit my friends in their mine.").open()
    }

    private fun craft(player: Player) {
        player.newDialogue().player(QUIZZICAL, CRAFT)
            .npc(DORIC, HAPPY, "I make amulets. I am the best maker of them in RuneScape!")
            .player(QUIZZICAL, "Do you have any to sell?")
            .npc(DORIC, NEUTRAL, "Not at the moment, sorry. Try again later.").open()
    }

    private fun handIn(player: Player) {
        val dialogue = player.newDialogue().npc(DORIC, QUIZZICAL, "Have you got my materials yet, traveller?")
        if (DoricsQuest.hasMaterials(player)) {
            dialogue.player(HAPPY, HAVE_MATERIALS)
                .npc(DORIC, HAPPY, "Many thanks, pass them here please. I can spare you some coins for your trouble.")
                .then(DoricsQuest::finish)
        } else {
            dialogue.player(SAD, "Sorry, I don't have them all yet.")
                .npc(DORIC, NEUTRAL, "Not to worry, stick at it. I need 6 clay, 4 copper ore and 2 iron ore.")
        }
        dialogue.open()
    }
}
