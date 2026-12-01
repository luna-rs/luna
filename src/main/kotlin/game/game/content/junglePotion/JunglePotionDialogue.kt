/* Adapted from LostCityRS/Content area_karamja/scripts/trufitus.rs2 at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.junglePotion

import api.predef.rand
import game.content.junglePotion.JunglePotion.Find
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder

/**
 * Trufitus's quest conversations and his ordinary purchase of clean jungle herbs.
 *
 * @author lare96
 */
object JunglePotionDialogue {
    const val BWANA = "What does Bwana mean?"
    const val COME_IN_PEACE = "Yes, of course I do."
    const val PROPOSITION = "A proposition eh? Sounds interesting!"
    const val OFFER_HELP = "Me? How can I help?"
    const val ACCEPT = "It sounds like just the challenge for me."
    const val HAND_OVER = "Of course!"
    const val LESSON = "Trufitus shows you some techniques in Herblore."
    const val EXPERIENCE = "You gain some experience in Herblore."

    private const val VILLAGE = "It's a nice village, where is everyone?"
    private const val VILLAGE_NAME = "Tai Bwo Wannai? What does that mean?"
    private const val BUSY = "I am sorry, but I am very busy."
    private const val CLUE = "Not yet, sorry, what's the clue again?"
    private const val GIVE = "Give it to Trufitus for the potion."
    private const val SELL = "Sell it to Trufitus."

    fun talk(player: Player) {
        val stage = JunglePotion.stage(player)
        val find = JunglePotion.currentFind(stage)
        when {
            find != null -> askForHerb(player, find)
            stage == JunglePotion.NOT_STARTED -> greet(player)
            stage == JunglePotion.ALL_HERBS_DELIVERED -> lesson(player)
            stage == JunglePotion.COMPLETE -> player.newDialogue()
                .trufitus("My greatest respects, Bwana. I have communed with my gods.",
                    "The future looks good for my people. With their blessings we will be safe here.")
                .then { JunglePotion.followUp(it) }.open()
            else -> player.newDialogue()
                .trufitus("Greetings once again, Bwana. I have no more news since we last spoke.").open()
        }
    }

    private fun greet(player: Player) {
        player.newDialogue()
            .trufitus("Greetings Bwana! I am Trufitus Shakaya of the Tai Bwo Wannai village.",
                "Welcome to our humble village.")
            .options(BWANA, ::meaningOfBwana, VILLAGE_NAME, ::meaningOfVillage, VILLAGE, ::askAboutVillage)
            .open()
    }

    private fun meaningOfBwana(player: Player) {
        player.newDialogue().player(BWANA)
            .trufitus("It means friend, and friends come in peace. I assume that you come in peace?")
            .options(COME_IN_PEACE, ::proposition, "What does a warrior like me know about peace?", {
                it.newDialogue().trufitus("When you grow weary of violence and seek a more enlightened path,",
                    "please pay me a visit. For now, I must attend to my people.").open()
            }).open()
    }

    private fun meaningOfVillage(player: Player) {
        player.newDialogue().player(VILLAGE_NAME)
            .trufitus("It means 'small clearing in the jungle', but it is now the name of our village.")
            .options(VILLAGE, ::askAboutVillage, BUSY, ::farewell).open()
    }

    private fun proposition(player: Player) {
        player.newDialogue().player(COME_IN_PEACE)
            .trufitus("Well, that is good news, as I may have a proposition for you.")
            .options(PROPOSITION, {
                plight(it.newDialogue().player(PROPOSITION))
            }, BUSY, ::farewell).open()
    }

    private fun askAboutVillage(player: Player) = plight(player.newDialogue().player(VILLAGE))

    private fun plight(dialogue: DialogueQueueBuilder) {
        dialogue.trufitus("My people are afraid to stay in the village. They have returned to the jungle.")
            .trufitus("I need to commune with the gods to learn our fate. You could help me gather some herbs.")
            .options(OFFER_HELP, ::explain, BUSY, ::farewell).open()
    }

    private fun explain(player: Player) {
        player.newDialogue().player(OFFER_HELP)
            .trufitus("I need special herbs for a potion that will help me speak to the gods.")
            .trufitus("Bring me each herb in turn and I will tell you where to look for the next one.",
                "In return, I will give you training in Herblore.")
            .options("I'm not sure I'm ready for the challenge.", ::farewell, ACCEPT, ::accept).open()
    }

    private fun accept(player: Player) {
        if (!JunglePotion.canStart(player)) {
            player.newDialogue().text("You must complete Druidic Ritual to start Jungle Potion.").open()
        } else if (JunglePotion.start(player)) {
            player.newDialogue().player(ACCEPT).trufitus("Excellent, Bwana! The first herb is Snake Weed.")
                .clue(Find.SNAKE_WEED).open()
        }
    }

    private fun farewell(player: Player) {
        player.newDialogue().trufitus("Very well, Bwana. May your journeys bring you much joy.").open()
    }

    private fun askForHerb(player: Player, find: Find) {
        player.newDialogue().trufitus("Hello Bwana, have you found the ${find.title}?")
            .options(HAND_OVER, { handOver(it, find) }, CLUE, {
                it.newDialogue().player(CLUE).clue(find).open()
            }).open()
    }

    internal fun dirtyHerb(player: Player) {
        player.newDialogue().trufitus("Sorry, Bwana. Please identify the herb so I can tell what it is.").open()
    }

    internal fun offerHerb(player: Player, find: Find, slot: Int) {
        if (JunglePotion.currentFind(JunglePotion.stage(player)) == find) {
            player.newDialogue().trufitus("Is that the ${find.title} for my potion, Bwana?")
                .options(GIVE, { handOver(it, find) }, SELL, { buy(it, find, slot) }).open()
        } else {
            buy(player, find, slot)
        }
    }

    private fun buy(player: Player, find: Find, slot: Int) {
        val inventory = player.inventory
        val herb = find.herb.identifiedItem
        if (!inventory.contains(slot, herb)) return
        val price = rand(1, 4)
        if (inventory.computeAmountForId(995) > Int.MAX_VALUE - price) {
            player.sendMessage("You cannot carry any more coins.")
            return
        }
        if (!inventory.remove(slot, herb)) return
        inventory.add(Item(995, price))
        val payment = if (price == 1) "a coin" else "$price coins"
        player.sendMessage("Trufitus gives you $payment for the ${find.title}.")
        player.newDialogue().trufitus("Many thanks for the herb, Bwana. I'll add it to my collection.").open()
    }

    private fun handOver(player: Player, find: Find) {
        val stage = JunglePotion.stage(player)
        if (JunglePotion.currentFind(stage) != find) return
        val inventory = player.inventory
        when {
            inventory.contains(find.herb.identified) && stage != find.foundStage ->
                player.newDialogue().trufitus("I need fresh ${find.title}, Bwana. Please pick some yourself.").open()
            inventory.contains(find.herb.identified) && JunglePotion.deliver(player, find) -> {
                val dialogue = player.newDialogue()
                    .give(find.herb.identifiedItem, "You give the ${find.title} to Trufitus.", false)
                val next = JunglePotion.currentFind(JunglePotion.stage(player))
                if (next != null) {
                    dialogue.trufitus("Many thanks for the ${find.title}, Bwana. The next herb is ${next.title}.")
                        .clue(next).open()
                } else {
                    dialogue.trufitus("Most excellent, Bwana! Now I can make the potion and commune with the gods.")
                        .trufitus("Many blessings on you. Please excuse me while I make the arrangements.")
                        .text(LESSON, EXPERIENCE).then { JunglePotion.finish(it) }.open()
                }
            }
            inventory.contains(find.herb.id) -> dirtyHerb(player)
            else -> player.newDialogue().trufitus("I still need the ${find.title} for the potion, Bwana.")
                .clue(find).open()
        }
    }

    private fun lesson(player: Player) {
        player.newDialogue().text(LESSON, EXPERIENCE).then { JunglePotion.finish(it) }.open()
    }

    private fun DialogueQueueBuilder.trufitus(vararg lines: String) = npc(JunglePotion.TRUFITUS, *lines)

    private fun DialogueQueueBuilder.clue(find: Find): DialogueQueueBuilder {
        find.clue.forEach { trufitus(it) }
        return this
    }
}
