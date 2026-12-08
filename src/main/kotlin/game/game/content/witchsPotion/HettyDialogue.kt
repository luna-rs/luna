package game.content.witchsPotion

import game.content.witchsPotion.WitchsPotion as Quest
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.HAPPY
import io.luna.game.model.mob.dialogue.Expression.SAD

/**
 * Handles Hetty's offer, ingredient hand-in and follow-up dialogue.
 *
 * @author lare96
 */
object HettyDialogue {
    const val ASK = "I am in search of a quest."
    const val ACCEPT = "Yes, help me explore my darker side."
    const val WHAT_DO_I_NEED = "What do I need?"
    const val HAVE_INGREDIENTS = "Yes, I've brought everything!"
    const val IS_IT_READY = "Well, is it ready?"
    const val BREWING = "Hetty adds the ingredients and chants. The cauldron begins to bubble."

    private const val WITCH = "I've heard that you are a witch."
    private const val DECLINE = "No, I have my principles."
    private const val CLARIFY = "You mean improve my magic?"
    private const val IMPROVE = "Yes, I'd like to improve my magic."
    private const val NOT_INTERESTED = "No, I'm not interested."
    private const val MYSTERIES = "Show me the mysteries of the dark arts."
    private const val INGREDIENTS = "You need an eye of newt, a rat's tail, an onion and a piece of burnt meat."

    fun talk(player: Player) {
        when (Quest.stage(player)) {
            0 -> player.newDialogue().npc(Quest.HETTY, "What could you want with an old woman like me?")
                .options(ASK, ::offer, WITCH, ::rumour).open()
            Quest.STARTED -> checkIngredients(player)
            Quest.POTION_READY -> player.newDialogue()
                .npc(Quest.HETTY, "Well, are you going to drink the potion?").open()
            Quest.COMPLETE -> player.newDialogue().npc(Quest.HETTY, HAPPY, "How's your magic coming along?")
                .player("I'm practising and slowly getting better.")
                .npc(Quest.HETTY, HAPPY, "Good, good.").open()
        }
    }

    private fun rumour(player: Player) {
        player.newDialogue().player(WITCH)
            .npc(Quest.HETTY, SAD, "Yes, word seems to be getting round.",
                "I fear the witch hunters of Falador may pay me a visit.").open()
    }

    private fun offer(player: Player) {
        player.newDialogue().player(ASK)
            .npc(Quest.HETTY, "Hmm, I might have something for you.")
            .npc(Quest.HETTY, HAPPY, "Would you like to become more proficient in the dark arts?")
            .options(ACCEPT, { explain(it, ACCEPT) }, DECLINE, {
                it.newDialogue().player(DECLINE).npc(Quest.HETTY, SAD, "Suit yourself.").open()
            }, CLARIFY, ::clarify).open()
    }

    private fun clarify(player: Player) {
        player.newDialogue().player(CLARIFY).text("Hetty sighs.")
            .npc(Quest.HETTY, "Yes, improve your magic.", "Do you have no sense of drama?")
            .options(IMPROVE, { explain(it, IMPROVE) }, NOT_INTERESTED, {
                it.newDialogue().player(NOT_INTERESTED)
                    .npc(Quest.HETTY, "Very few are at first. You'll be drawn back here, I think.").open()
            }, MYSTERIES, { explain(it, MYSTERIES) }).open()
    }

    private fun explain(player: Player, reply: String) {
        player.newDialogue().player(reply)
            .npc(Quest.HETTY, HAPPY, "I'll brew a potion to bring out your darker side.")
            .npc(Quest.HETTY, "I'll need a few ingredients first.")
            .player(WHAT_DO_I_NEED)
            .then {
                if (Quest.start(it)) it.newDialogue().npc(Quest.HETTY, INGREDIENTS)
                    .player("Great, I'll go and get them.").open()
            }.open()
    }

    private fun checkIngredients(player: Player) {
        val dialogue = player.newDialogue().npc(Quest.HETTY, HAPPY, "Have you found my potion ingredients?")
        if (Quest.hasIngredients(player)) {
            dialogue.player(HAVE_INGREDIENTS).npc(Quest.HETTY, HAPPY, "Excellent. May I have them?")
                .text(BREWING)
                .player(IS_IT_READY)
                .then {
                    if (Quest.handIn(it)) {
                        it.newDialogue().npc(Quest.HETTY, HAPPY, "Now drink from the cauldron.").open()
                    } else {
                        it.newDialogue().npc(Quest.HETTY, INGREDIENTS).open()
                    }
                }
        } else {
            dialogue.player("I'm still looking.").npc(Quest.HETTY, INGREDIENTS)
        }
        dialogue.open()
    }
}
