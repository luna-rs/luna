package game.content.gertrudesCat

import game.content.gertrudesCat.GertrudesCat as Quest
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Gertrude and her children's story dialogue, alongside her regular pet-cat service.
 *
 * @author lare96
 */
object GertrudeDialogue {
    const val ASK_ABOUT_FLUFFS = "Ask about Fluffs."
    const val ASK_ABOUT_PETS = "Talk about pet cats."
    const val ACCEPT = "Well, I suppose I could."
    const val ASK_PRICE = "What will make you tell me?"
    const val PAY = "Okay then, I'll pay."

    fun talk(player: Player, petService: (Player) -> Unit) {
        if (Quest.stage(player) == Quest.COMPLETE) {
            petService(player)
            return
        }
        player.newDialogue().npc(Quest.GERTRUDE, "Hello, what can I do for you?")
            .options(ASK_ABOUT_FLUFFS, ::fluffs, ASK_ABOUT_PETS, petService)
            .open()
    }

    private fun fluffs(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> {
                startOptions(player)
                return
            }
            Quest.STARTED -> dialogue.npc(Quest.GERTRUDE, "Have you seen Fluffs? Try asking Shilop or Wilough at the market.")
            Quest.PAID -> dialogue.npc(Quest.GERTRUDE, "Did the boys help? I hope you can find Fluffs.")
            Quest.FED_MILK -> dialogue
                .npc(Quest.GERTRUDE, "If she still won't leave, she might be hungry.", "She loves raw sardines seasoned with doogle leaves.")
                .npc(Quest.GERTRUDE, "Look for doogle leaves in the woods behind my house.")
            Quest.FED_SARDINE -> dialogue.npc(Quest.GERTRUDE, "She ate the sardine and still won't leave?", "There must be something keeping her there.")
            Quest.RESCUED -> dialogue
                .npc(Quest.GERTRUDE, "You're back! Thank you! Fluffs just came home with her kitten.")
                .npc(Quest.GERTRUDE, "If you hadn't found her kitten, it would have died out there.")
                .npc(Quest.GERTRUDE, "I don't have much, but I can give you a warm meal.")
                .then(Quest::finish)
        }
        dialogue.open()
    }

    private fun startOptions(player: Player, askAgain: Boolean = false) {
        val dialogue = player.newDialogue()
        if (askAgain) dialogue.npc(Quest.GERTRUDE, "I can offer a warm meal. Can you help?")
        else dialogue.npc(Quest.GERTRUDE, "I've lost Fluffs, my cat. She's been with me for almost a decade.",
                          "Could you look for her while I keep an eye on the children?")
        dialogue.options(ACCEPT, {
            Quest.start(it)
            it.newDialogue().npc(Quest.GERTRUDE, "Thank you! My sons Shilop and Wilough saw her last.",
                                  "They'll be out in the marketplace.").open()
        }, "What's in it for me?", { startOptions(it, askAgain = true) },
            "Sorry, I'm too busy to help.", {
                it.newDialogue().npc(Quest.GERTRUDE, "I'll have to find someone else.").open()
            }).open()
    }

    fun child(player: Player, child: Npc) {
        val id = child.id
        val sibling = if (id == Quest.SHILOP) Quest.WILOUGH else Quest.SHILOP
        val nearby = player.world.locator.findNpcs(child, 3) { it.id == sibling }.any()
        val witness = if (nearby) sibling else id
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> dialogue.npc(id, "I don't talk to strange old people.")
            Quest.STARTED -> dialogue
                .npc(id, "I didn't mean to take it! I just forgot to pay.")
                .npc(witness, "Fluffs followed me to our secret play area. I haven't seen her since.")
                .options("Tell me, or I'll hurt you.", {
                    it.newDialogue().npc(witness, "You wouldn't! I'd have you behind bars by nightfall.").open()
                }, ASK_PRICE, { askForPayment(it, id, witness) },
                    "Never mind. It's Fluffs' loss.", {
                        it.newDialogue().npc(witness, "I'm sure Mum will get over it.").open()
                    })
            Quest.PAID -> dialogue.npc(id, "Look in the old lumber mill, northeast of here.", "It's just beyond the Jolly Boar Inn.")
            else -> dialogue.npc(id, "I can beat anyone up, you know!")
        }
        dialogue.open()
    }

    private fun askForPayment(player: Player, child: Int, witness: Int) {
        val dialogue = player.newDialogue().npc(child, "We're a bit short on cash.")
        if (witness != child) {
            dialogue.npc(witness, "Ten coins.")
            dialogue.npc(child, "Ten coins?! I'll handle this.")
        }
        dialogue.npc(child, "A hundred coins should cover it. What do you say?")
            .options("I'm not paying you a penny.", {
                it.newDialogue().npc(child, "I'll find another way to make money.").open()
            }, PAY, { Quest.pay(it, child) })
            .open()
    }
}
