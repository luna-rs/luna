package game.content.grandTree

import api.predef.ext.*
import game.content.grandTree.GrandTree as Quest
import game.content.grandTree.GrandTree.imprisoned
import game.content.grandTree.GrandTree.shipyardPassword
import game.content.grandTree.GrandTree.shipyardOffice
import game.content.monkeyMadness.MmNarnode
import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * Player conversations and evidence handovers for The Grand Tree.
 *
 * @author lare96
 */
object GrandTreeDialogue {
    const val WORRIED = "You seem worried, what's up?"
    const val HELP = "I'd be happy to help!"
    const val TRANSLATE = "I think so!"
    const val PASSWORD = "I know the password."
    const val TAKE_CART = "I'll get in the cart."

    private val translation = listOf(
        listOf("King Narnode must be stopped, he is a madman!", "Praise be to the great Zamorak!",
            "Do you have any bread? I do like bread.", "The time has come to attack!", "None of the above."),
        listOf("The tree is fine, you have nothing to fear.", "You must come and see me!",
            "The tree needs watering after the drought.", "Grave danger lies ahead.", "None of the above."),
        listOf("Time is of the essence!", "A man came to me with the King's seal.",
            "There is no need for haste.", "You must act now or we will all die!", "None of the above."),
        listOf("I gave the man Daconia rocks.", "You must use force!", "Use a bucket of milk from a scared cow.",
            "Take this banana to him.", "None of the above."),
        listOf("All will be fine on the third night.", "You must wait till the second night.",
            "Nothing will help us now!", "And Daconia rocks will kill the tree!"))
    private val translationAnswers = listOf(4, 4, 1, 0, 3)
    val translationOptions = listOf(TRANSLATE) + translation.mapIndexed { index, options ->
        options[translationAnswers[index]]
    }

    private val passwordChoices = listOf(listOf("Ka.", "Ko.", "Ke."), listOf("Lo.", "Lu.", "Le."),
        listOf("Mon.", "Min.", "Men."))
    private val passwordAnswers = listOf(0, 1, 1)
    val passwordOptions = listOf(PASSWORD) + passwordChoices.mapIndexed { index, options ->
        options[passwordAnswers[index]]
    }
    private val questions = listOf("How's Glough? Still with his wife?", "What's Glough's favourite dish?",
        "What's the name of his new girlfriend?")
    private val foremanChoices = listOf(
        listOf("Yes, they're getting on great.", "Always arguing as usual!", "Sadly his wife is no longer with us!"),
        listOf("He loves tangled toads legs.", "He loves worm holes.", "He loves choc bombs."),
        listOf("Anita.", "Alia.", "Elena."))
    private val foremanAnswers = listOf(2, 1, 0)
    val foremanOptions = foremanChoices.mapIndexed { index, options -> options[foremanAnswers[index]] }

    fun king(player: Player, npc: Npc) {
        val underground = npc.basePosition.y > 6400
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            0 -> if (underground) foundations(player) else dialogue
                .npc(Quest.KING, "Welcome, traveller. I'm King Narnode. It's nice to see an outsider.")
                .options(WORRIED, {
                    it.newDialogue().npc(Quest.KING, Expression.SAD, "Can I speak to you in confidence?")
                        .npc(Quest.KING, "Follow me down to the foundations.")
                        .then { guest ->
                            Entrances.travel(guest, Quest.foundationLanding, delay = 2, animation = 827,
                                onArrival = ::foundations)
                        }.open()
                }, "I'll be off now.", {}).open()
            Quest.STARTED -> dialogue.npc(Quest.KING, "Hazelmere lives on an island east of Yanille.")
                .npc(Quest.KING, "Give him the bark sample and translate his reply.")
                .then {
                    if (Quest.stage(it) == Quest.STARTED) {
                        Quest.give(it, Quest.BARK)
                        Quest.give(it, Quest.BOOK)
                    }
                }.open()
            Quest.HAZELMERE -> dialogue.npc(Quest.KING, "Did you find Hazelmere? Could you understand him?")
                .options(TRANSLATE, { translate(it, 0, true) }, "No, I need to go back.", { Quest.give(it, Quest.BOOK) })
                .open()
            Quest.TRANSLATED -> dialogue.npc(Quest.KING, "Have you spoken to Glough? He lives just outside the tree.")
                .open()
            Quest.GLOUGH_TOLD -> dialogue.npc(Quest.KING, "Glough found a human with three Daconia rocks.")
                .npc(Quest.KING, "You can talk to the prisoner at the top of the tree.")
                .then {
                    if (Quest.advance(it, Quest.GLOUGH_TOLD, Quest.PRISONER_FOUND)) GrandTreeScenes.restore(it)
                }.open()
            Quest.PRISONER_FOUND -> dialogue.npc(Quest.KING, "The prisoner is at the top of the tree.").open()
            Quest.PRISONER_SPOKEN, Quest.JOURNAL_FOUND ->
                dialogue.npc(Quest.KING, "Glough wouldn't falsely accuse anyone. Speak to him if you're concerned.").open()
            Quest.RELEASED -> dialogue.npc(Quest.KING, "Glough is looking for you. Speak to my pilot.").open()
            Quest.ORDER_FOUND, Quest.ANITA_CLUE ->
                dialogue.npc(Quest.KING, "I can't believe Glough would do that. Have you any proof?").open()
            Quest.PLANS_FOUND -> receivePlans(player)
            Quest.TWIGS_GIVEN -> dialogue.npc(Quest.KING, "I can't see how these twigs will help. Here are any you've lost.")
                .then {
                    if (Quest.stage(it) == Quest.TWIGS_GIVEN) {
                        Quest.twigs.forEachIndexed { index, id -> if (!Quest.placed(it, index)) Quest.give(it, id) }
                        Quest.give(it, Quest.BOOK)
                    }
                }.open()
            Quest.TRAPDOOR_SOLVED -> dialogue.npc(Quest.KING, "I have no time for stories. The tree is still dying!").open()
            Quest.DEMON_DEFEATED -> if (underground) dialogue
                .npc(Quest.KING, Expression.SHOCKED, "Glough set a demon on you? Guards, check that passage!")
                .npc(Quest.GUARD, "We found Glough hiding among the Daconia rocks!")
                .npc(Quest.KING, "Call off the training. The humans aren't attacking!")
                .npc(Quest.KING, "There must be more Daconia hidden in the roots. Help us search.")
                .then(Quest::startSearch).open()
            else dialogue.npc(Quest.KING, "Meet me beneath the Grand Tree.").open()
            Quest.SEARCHING_ROOTS -> if (!player.inventory.contains(Quest.DACONIA)) {
                dialogue.npc(Quest.KING, "Keep searching the roots beneath the tree. There must be another rock.").open()
            } else dialogue.npc(Quest.KING, Expression.HAPPY, "That's the Daconia rock! The tree is already recovering.")
                .npc(Quest.KING, "You saved the Grand Tree and helped bring peace between gnomes and humans.")
                .then(Quest::finish).open()
            Quest.COMPLETE -> if (!MmNarnode.talk(player, npc)) {
                dialogue.npc(Quest.KING, Expression.HAPPY, "The tree is better than ever, thanks to you!").open()
            }
        }
    }

    private fun foundations(player: Player) {
        player.newDialogue().npc(Quest.KING, "These roots are the foundations of the stronghold.")
            .npc(Quest.KING, Expression.SAD, "The tree is dying. Would you help us discover what's happening?")
            .options("I'm sorry, I don't want to get involved.", {
                it.newDialogue().npc(Quest.KING, "I understand. I'll show you the way out.")
                    .then { guest -> Entrances.travel(guest, Quest.kingTrapdoor.translate(1, 0), animation = 828) }.open()
            }, HELP, {
                it.newDialogue().npc(Quest.KING, "Take a sample of the bark to Hazelmere, on an island east of Yanille.")
                    .npc(Quest.KING, "He speaks the old tongue. Use this book to translate his reply.")
                    .then { guest ->
                        val missing = listOf(Quest.BARK, Quest.BOOK).filterNot { guest.inventory.contains(it) }
                        if (guest.inventory.computeRemainingSize() < missing.size) {
                            guest.sendMessage("You need space for the bark sample and translation book.")
                        } else if (Quest.advance(guest, 0, Quest.STARTED)) {
                            missing.forEach { id -> guest.inventory.add(Item(id)) }
                            Entrances.travel(guest, Quest.kingTrapdoor.translate(1, 0), delay = 1, animation = 828)
                        }
                    }.open()
            }).open()
    }

    fun hazelmere(player: Player) {
        player.newDialogue().npc(Quest.HAZELMERE, "Blah, blah... Daconia... blah, blah.")
            .then {
                when (Quest.stage(it)) {
                    Quest.STARTED -> if (it.inventory.remove(Quest.BARK)) {
                        if (!Quest.owned(it, Quest.MESSAGE)) it.inventory.add(Item(Quest.MESSAGE))
                        Quest.advance(it, Quest.STARTED, Quest.HAZELMERE)
                        it.sendMessage("Hazelmere takes the bark and writes a message for you.")
                    } else it.sendMessage("You still need to bring Hazelmere the bark sample.")
                    Quest.HAZELMERE -> if (Quest.give(it, Quest.MESSAGE)) it.sendMessage("Hazelmere gives you another scroll.")
                }
            }.open()
    }

    private fun translate(player: Player, line: Int, correct: Boolean) {
        val dialogue = player.newDialogue()
        if (line == translation.size) {
            if (!correct) {
                dialogue.npc(Quest.KING, "That doesn't sound like Hazelmere. Please check the translation.").open()
            } else dialogue.npc(Quest.KING, "Someone forged my seal! Hazelmere created the stones as a precaution.")
                .npc(Quest.KING, "They can kill the tree. Warn Glough, my chief tree guardian.")
                .then { Quest.advance(it, Quest.HAZELMERE, Quest.TRANSLATED) }.open()
            return
        }
        dialogue.npc(Quest.KING, if (line == 0) "What did Hazelmere say?" else "Go on.")
            .options(translation[line].mapIndexed { index, answer ->
                DialogueOption(answer) { translate(it, line + 1, correct && index == translationAnswers[line]) }
            }).open()
    }

    fun glough(player: Player, npc: Npc) {
        if (npc is GrandTreeScenes.SceneNpc) {
            if (npc.owner === player) GrandTreeScenes.challenge(player, npc)
            return
        }
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.TRANSLATED -> dialogue.npc(Quest.GLOUGH, "Can't you see I'm eating my worm hole?")
                .npc(Quest.GLOUGH, "The Daconia rocks were taken? I knew humans couldn't be trusted!")
                .npc(Quest.GLOUGH, "I'll take care of this. Go back to the King.")
                .then { Quest.advance(it, Quest.TRANSLATED, Quest.GLOUGH_TOLD) }.open()
            Quest.JOURNAL_FOUND -> dialogue.npc(Quest.GLOUGH, Expression.ANGRY, "How dare you accuse me! Guards!")
                .then {
                    if (Quest.stage(it) == Quest.JOURNAL_FOUND) {
                        it.imprisoned = true
                        Entrances.travel(it, Quest.jail, delay = 2, onArrival = GrandTreeScenes::restore)
                    }
                }.open()
            Quest.ORDER_FOUND -> dialogue.npc(Quest.GLOUGH, "You think the gnomes won't follow me? You'll see.").open()
            else -> dialogue.npc(Quest.GLOUGH, "Stay out of my affairs, human!").open()
        }
    }

    fun charlie(player: Player) {
        val dialogue = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.PRISONER_FOUND -> dialogue.npc(Quest.CHARLIE, "Glough paid me to take a seal to a gnome on a hill.")
                .npc(Quest.CHARLIE, "I brought him the rocks. Then he locked me in here. Search his house.")
                .then { Quest.advance(it, Quest.PRISONER_FOUND, Quest.PRISONER_SPOKEN) }.open()
            Quest.JOURNAL_FOUND -> {
                dialogue.npc(Quest.CHARLIE, "Glough sent me to the Karamja shipyard with gold.")
                    .npc(Quest.CHARLIE, "Speak to the foreman. The password is Ka-Lu-Min.")
                if (player.imprisoned && player.position == Quest.jail) release(dialogue) else dialogue.open()
            }
            Quest.RELEASED -> dialogue.npc(Quest.CHARLIE, "The foreman is at the Karamja shipyard. Remember Ka-Lu-Min.").open()
            Quest.ORDER_FOUND -> dialogue.npc(Quest.CHARLIE, "Glough left his chest key with his girlfriend Anita.")
                .npc(Quest.CHARLIE, "She lives just west of the toad swamp.")
                .then { Quest.advance(it, Quest.ORDER_FOUND, Quest.ANITA_CLUE) }.open()
            Quest.ANITA_CLUE -> dialogue.npc(Quest.CHARLIE, "Try Anita, west of the toad swamp.").open()
            Quest.PLANS_FOUND -> dialogue.npc(Quest.CHARLIE, "Show the invasion plans to the King.").open()
            else -> dialogue.npc(Quest.CHARLIE, "I don't want to talk.").open()
        }
    }

    private fun release(dialogue: DialogueQueueBuilder) {
        dialogue.npc(Quest.KING, "Glough had no right to arrest you. I'll let you out.")
            .npc(Quest.KING, "Let my pilot fly you away until things calm down.")
            .then {
                if (it.imprisoned && Quest.stage(it) == Quest.JOURNAL_FOUND) {
                    Entrances.travel(it, Quest.jailExit, delay = 1) { freed ->
                        if (Quest.advance(freed, Quest.JOURNAL_FOUND, Quest.RELEASED)) freed.imprisoned = false
                    }
                }
            }.open()
    }

    fun anita(player: Player) {
        val dialogue = player.newDialogue()
        if (Quest.stage(player) !in Quest.ANITA_CLUE..Quest.PLANS_FOUND || Quest.owned(player, Quest.KEY)) {
            dialogue.npc(Quest.ANITA, "I'm busy cleaning.").open()
        } else dialogue.npc(Quest.ANITA, "You've been helping the King, haven't you?")
            .npc(Quest.ANITA, "Please give this key to Glough. He left it here last night.")
            .then {
                if (Quest.stage(it) in Quest.ANITA_CLUE..Quest.PLANS_FOUND && Quest.give(it, Quest.KEY)) {
                    it.sendMessage("Anita gives you Glough's key.")
                }
            }.open()
    }

    private fun receivePlans(player: Player) {
        if (!player.inventory.contains(Quest.PLANS)) {
            player.newDialogue().npc(Quest.KING, "Please bring me the invasion plans.").open()
            return
        }
        player.newDialogue().npc(Quest.KING, "If these are real, this is terrible.")
            .npc(Quest.KING, "My guards found only these odd twigs. I still can't be sure Glough is behind this.")
            .then {
                val missing = Quest.twigs.filterNot(it.inventory::contains)
                if (it.inventory.computeRemainingSize() + 1 < missing.size) {
                    it.sendMessage("You need room for the four twigs.")
                } else if (it.inventory.contains(Quest.PLANS) && Quest.advance(it, Quest.PLANS_FOUND, Quest.TWIGS_GIVEN)) {
                    it.inventory.remove(Quest.PLANS)
                    missing.shuffled().forEach { id -> it.inventory.add(Item(id)) }
                }
            }.open()
    }

    fun shipyardWorker(player: Player) {
        val dialogue = player.newDialogue()
        if (Quest.stage(player) !in Quest.RELEASED..Quest.ORDER_FOUND || player.shipyardPassword) {
            dialogue.npc(Quest.SHIPYARD_WORKER, "We're busy with the ships. The foreman is further east.").open()
        } else dialogue.npc(Quest.SHIPYARD_WORKER, "This is a private order. Do you have the password?")
            .options(PASSWORD, { password(it, 0, true) }, "I'll leave you to your work.", {}).open()
    }

    private fun password(player: Player, part: Int, correct: Boolean) {
        val dialogue = player.newDialogue()
        if (part == passwordChoices.size) {
            dialogue.npc(Quest.SHIPYARD_WORKER, if (correct) "That's right. The foreman will speak to you."
            else "That's the wrong password.").then {
                if (correct && Quest.stage(it) in Quest.RELEASED..Quest.ORDER_FOUND) it.shipyardPassword = true
            }.open()
            return
        }
        dialogue.npc(Quest.SHIPYARD_WORKER, if (part == 0) "How does it start?" else "And then?")
            .options(passwordChoices[part].mapIndexed { index, answer ->
                DialogueOption(answer) { password(it, part + 1, correct && index == passwordAnswers[part]) }
            }).open()
    }

    fun foreman(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            !canGetOrder(player) -> dialogue.npc(Quest.FOREMAN, "I'm too busy to talk.").open()
            !player.shipyardPassword -> dialogue.npc(Quest.FOREMAN, "Ask the worker at the gate about the password.").open()
            npc is GrandTreeScenes.SceneNpc && npc.owner === player -> foremanQuiz(player, npc, 0)
            npc is GrandTreeScenes.SceneNpc -> return
            else -> dialogue.npc(Quest.FOREMAN, "Glough sent you? Follow me to my office.")
                .then {
                    it.shipyardOffice = true
                    Entrances.travel(it, Quest.foremanOffice.translate(0, 1), delay = 2,
                        onArrival = GrandTreeScenes::restore)
                }.open()
        }
    }

    private fun foremanQuiz(player: Player, npc: Npc, question: Int) {
        val dialogue = player.newDialogue()
        if (question == questions.size) {
            dialogue.npc(Quest.FOREMAN, "Glough wants thirty battleships, enough for three hundred troops.")
                .npc(Quest.FOREMAN, "Here's the order for the lumber he promised.")
                .then {
                    if (!canGetOrder(it) || !it.shipyardPassword) return@then
                    if (Quest.give(it, Quest.ORDER)) {
                        Quest.advance(it, Quest.RELEASED, Quest.ORDER_FOUND)
                        it.sendMessage("The foreman gives you the lumber order.")
                    } else it.sendMessage("You need room for the lumber order.")
                }.open()
            return
        }
        dialogue.npc(Quest.FOREMAN, questions[question])
            .options(foremanChoices[question].mapIndexed { index, choice ->
                DialogueOption(choice) {
                    if (index == foremanAnswers[question]) foremanQuiz(it, npc, question + 1)
                    else {
                        npc.speak("Die, impostor!")
                        npc.combat.attack(it)
                    }
                }
            }).open()
    }

    internal fun canGetOrder(player: Player) =
        Quest.stage(player) in Quest.RELEASED..Quest.ORDER_FOUND && !Quest.owned(player, Quest.ORDER)

    fun femi(player: Player) {
        val fled = Quest.stage(player) == Quest.ORDER_FOUND
        val varp = PersistentVarp.GRAND_TREE_FEMI
        val helped = player.varpManager.getValue(varp)
        val dialogue = player.newDialogue()
        if (!fled) {
            dialogue.npc(Quest.FEMI, "Could you help me lift these boxes?")
                .options("OK then.", { it.varpManager.setValue(varp, 2) },
                    "Sorry, I'm a bit busy.", { if (helped != 2) it.varpManager.setValue(varp, 1) }).open()
        } else {
            val fee = if (helped == 1) 1000 else 0
            val offer = if (fee == 0) "Jump into the cart. I'll take you in with the delivery."
            else "I'll take you in for a thousand coins."
            dialogue.npc(Quest.FEMI, offer).options(TAKE_CART, {
                if (Quest.stage(it) != Quest.ORDER_FOUND) return@options
                if (fee == 0 || it.inventory.remove(Item(995, fee))) {
                    Entrances.travel(it, Position(2459, 3409), delay = 2, animation = 828)
                } else it.sendMessage("You don't have a thousand coins.")
            }, "I'll walk.", {}).open()
        }
    }
}
