// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.monksFriend

import game.content.monksFriend.MonksFriend as Quest
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*

/**
 * Brother Omad and Brother Cedric's native conversations and material hand-ins.
 *
 * @author lare96
 */
object MonksFriendDialogue {
    const val WHY = "Why can't you sleep, what's wrong?"
    const val HELP = "Can I help at all?"
    const val WHO = "Who's Brother Cedric?"
    const val WHERE = "Where should I look?"
    const val CART = "Yes, I'd be happy to!"

    fun omad(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> dialogue.npc(Quest.OMAD, SLEEPY, "Oh, hello... I'm so tired! I haven't slept in a week!")
                .options(WHY, ::why, "Sorry, I'm too busy!", { it.overlays.closeWindows() }).open()
            Quest.FIND_BLANKET -> {
                dialogue.npc(Quest.OMAD, SLEEPY, "Hello again. Please tell me you have the blanket.")
                if (Quest.BLANKET in player.inventory) {
                    dialogue.npc(Quest.OMAD, HAPPY, "You've found it! Well done. Now I might finally get some rest.")
                        .then {
                            if (Quest.deliver(it, Quest.FIND_BLANKET, Quest.BLANKET)) {
                                it.sendMessage("You hand Brother Omad the child's blanket.")
                            }
                        }
                } else dialogue.npc(Quest.OMAD, SAD, "Please look for it in the cave beneath the ring of stones.")
                dialogue.open()
            }
            Quest.RETURNED_BLANKET -> dialogue.npc(Quest.OMAD, HAPPY, "I'm sleeping much better! Now I can organise Brother Androe's son's first birthday party.")
                .npc(Quest.OMAD, NEUTRAL, "We just need Brother Cedric to return with the wine.")
                .options(WHO, ::who, "Enjoy the party!", { it.overlays.closeWindows() }).open()
            Quest.FIND_CEDRIC -> dialogue.npc(Quest.OMAD, NEUTRAL, "Have you found Brother Cedric? We need that wine!").open()
            Quest.FIND_WATER -> dialogue.npc(Quest.OMAD, HAPPY, "Please try your best to get Cedric back here.").open()
            Quest.GIVEN_WATER, Quest.FIX_CART -> dialogue.npc(Quest.OMAD, WORRIED, "Could you help Cedric fix his cart?").open()
            Quest.FIXED_CART -> dialogue.npc(Quest.OMAD, HAPPY, "Cedric is on his way? Excellent! Now we can party!")
                .npc(Quest.OMAD, HAPPY, "I have little to repay you with, but please take these rune stones.")
                .npc(Quest.OMAD, HAPPY, "Let's party!").then { Quest.finish(it, npc) }.open()
            Quest.COMPLETE -> dialogue.npc(Quest.OMAD, HAPPY, "*Hiccup* That was some party!").open()
        }
    }

    private fun why(player: Player) {
        player.newDialogue().player(QUIZZICAL, WHY)
            .npc(Quest.OMAD, SAD, "It's Brother Androe's son. Some thieves stole his favourite sleeping blanket last week!")
            .npc(Quest.OMAD, SAD, "He won't rest until it is returned, and neither can I.")
            .options(HELP, ::help, "I hope you find his blanket.", { it.overlays.closeWindows() }).open()
    }

    private fun help(player: Player) {
        player.newDialogue().player(NEUTRAL, HELP)
            .npc(Quest.OMAD, NEUTRAL, "We are peaceful men, so we'd be grateful for your help.")
            .npc(Quest.OMAD, NEUTRAL, "The thieves hide in a secret cave beneath a ring of stones in the forest.")
            .npc(Quest.OMAD, WORRIED, "Please bring the blanket back!").then { Quest.advance(it, Quest.NOT_STARTED) }.open()
    }

    private fun who(player: Player) {
        player.newDialogue().player(QUIZZICAL, WHO)
            .npc(Quest.OMAD, NEUTRAL, "He's a member of our order. We sent him to collect wine three days ago, but he never returned.")
            .npc(Quest.OMAD, WORRIED, "He probably got drunk and lost in the forest. Could you find him?")
            .options("I've no time for that, sorry.", { it.overlays.closeWindows() }, WHERE, ::where,
                "Can I come to the party?", { it.newDialogue().npc(Quest.OMAD, NEUTRAL, "Of course, but we need the wine first.").open() }).open()
    }

    private fun where(player: Player) {
        player.newDialogue().player(QUIZZICAL, WHERE)
            .npc(Quest.OMAD, HAPPY, "He won't be far. Probably out in the forest.")
            .then { Quest.advance(it, Quest.RETURNED_BLANKET) }.open()
    }

    fun cedric(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.FIND_CEDRIC -> dialogue.npc(Quest.CEDRIC, CONFUSED, "Yesshh, I'm very, very drunk... hic... up!")
                .npc(Quest.CEDRIC, WORRIED, "Oh dear, the wine for the party! Please find me a jug of water so I can sober up.")
                .then { Quest.advance(it, Quest.FIND_CEDRIC) }.open()
            Quest.FIND_WATER -> {
                dialogue.npc(Quest.CEDRIC, CONFUSED, "Oh my head! I need a jug of water.")
                if (Quest.WATER in player.inventory) {
                    dialogue.npc(Quest.CEDRIC, HAPPY, "Gulp... gulp... Aah, that's better!")
                        .onLastOpen { if (Quest.deliver(it, Quest.FIND_WATER, Quest.WATER)) it.sendMessage("You hand Cedric a jug of water.") }
                    cartOffer(dialogue)
                } else dialogue.npc(Quest.CEDRIC, SAD, "Please bring me some water!")
                dialogue.open()
            }
            Quest.GIVEN_WATER -> {
                cartOffer(dialogue)
                dialogue.open()
            }
            Quest.FIX_CART -> {
                dialogue.npc(Quest.CEDRIC, QUIZZICAL, "Did you manage to get some wood?")
                if (Quest.LOGS in player.inventory) dialogue.npc(Quest.CEDRIC, HAPPY, "Well done! I'll fix the cart. Tell Brother Omad I'll be there soon.")
                    .then { if (Quest.deliver(it, Quest.FIX_CART, Quest.LOGS)) it.sendMessage("You hand Cedric some logs.") }
                else dialogue.npc(Quest.CEDRIC, SAD, "I still need some logs to fix the cart.")
                dialogue.open()
            }
            Quest.FIXED_CART -> dialogue.npc(Quest.CEDRIC, NEUTRAL, "I'm almost done. Please tell Omad I'll be back soon.").open()
            Quest.COMPLETE -> dialogue.npc(Quest.CEDRIC, HAPPY, "Brother Omad sends his thanks! He won't be in a fit state to thank you in person.").open()
            else -> dialogue.npc(Quest.CEDRIC, CONFUSED, "Honey, money, women and wine! Yesshh... hic!").open()
        }
    }

    private fun cartOffer(dialogue: io.luna.game.model.mob.dialogue.DialogueQueueBuilder) {
        dialogue.npc(Quest.CEDRIC, NEUTRAL, "Now I just need to fix this cart and we can party. Could you help?")
            .options("No, I've helped enough monks today!", { it.overlays.closeWindows() }, CART, ::acceptCart)
    }

    private fun acceptCart(player: Player) {
        if (Quest.stage(player) != Quest.GIVEN_WATER) return
        player.newDialogue().player(HAPPY, CART)
            .npc(Quest.CEDRIC, HAPPY, "Excellent! I just need some wood.")
            .then { Quest.advance(it, Quest.GIVEN_WATER) }.open()
    }
}
