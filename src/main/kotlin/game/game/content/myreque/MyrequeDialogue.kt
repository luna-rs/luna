package game.content.myreque

import api.predef.ext.*
import game.content.mortMyre.MortMyre
import game.content.myreque.MyrequeQuest as Quest
import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Vanstrom's request, Cyreg's negotiations, Curpile's questions and the Myreque conversations.
 *
 * @author lare96
 */
object MyrequeDialogue {
    const val ASK_HELP = "Why do they need help? Are they in trouble?"
    const val OFFER = "Perhaps I could help you out here."
    const val ACCEPT = "Yes, I'll do it!"
    const val PERSUADE_1 = "Well, I guess they'll just die without weapons."
    const val PERSUADE_2 = "Resourceful enough to get their own steel weapons?"
    const val PERSUADE_3 = "If you don't tell me, their deaths are on your head!"
    const val PERSUADE_4 = "What kind of a man are you to say that you don't care?"
    const val GIVE_PLANKS = "Give wooden planks to Cyreg."
    const val HELP_GUARD = "I've come to help the Myreque, I've brought weapons."
    const val EXIT = "How do I get out of here?"
    const val LEAVE = "Ok, thanks."

    fun tavern(player: Player, npc: Npc) {
        if (!MyrequeScene.owns(player, npc)) return
        when (Quest.stage(player)) {
            Quest.UNSTARTED -> {
                if (!Quest.canStart(player)) {
                    player.newDialogue().npc(Quest.VANSTROM, "I'm concerned about some friends of mine.",
                        "Perhaps you should help the Nature Spirit first.").openQueued()
                    return
                }
                player.newDialogue().npc(Quest.VANSTROM, "Hello there, stranger. Some friends of mine are in dire need of assistance.")
                    .options(ASK_HELP, {
                        it.newDialogue().npc(Quest.VANSTROM, "The Myreque resist the vampires that rule Morytania, but they are short of weapons.")
                            .options(OFFER, {
                                it.newDialogue().npc(Quest.VANSTROM, "They need a steel longsword, two steel swords, a dagger, a mace and a warhammer.",
                                    "Speak to the boatman in Mort'ton. He may need some persuasion to tell you where to go.")
                                    .options(ACCEPT, { seeker ->
                                        if (Quest.canStart(seeker) && Quest.advance(seeker, Quest.UNSTARTED, Quest.STARTED)) {
                                            seeker.newDialogue().npc(Quest.VANSTROM, "That's great news, my friend!").openQueued()
                                        }
                                    }, "Sorry, I can't do it!", {}).openQueued()
                            }, LEAVE, {}).openQueued()
                    }, LEAVE, {}).openQueued()
            }
            Quest.FOUND_EXIT -> player.newDialogue()
                .npc(Quest.STRANGER, "Hello friend, what can I do for you?")
                .npc(Quest.STRANGER, "Who did you think I was?")
                .then {
                    if (Quest.advance(it, Quest.FOUND_EXIT, Quest.SPOKE_TO_STRANGER)) finish(it)
                }.openQueued()
            Quest.SPOKE_TO_STRANGER -> finish(player)
            Quest.COMPLETE -> player.newDialogue().npc(Quest.STRANGER, "I think we've been through this before, haven't we?").openQueued()
            in Quest.AMBUSH..Quest.TOLD_EXIT, Quest.DISCOVERED_WALL ->
                player.newDialogue().npc(Quest.STRANGER, "Hello friend. What can I do for you?").openQueued()
            else -> player.newDialogue().npc(Quest.VANSTROM,
                "Take the steel weapons to the Myreque. The boatman in Mort'ton may be able to help you.").openQueued()
        }
    }

    private fun finish(player: Player) {
        player.newDialogue().npc(Quest.STRANGER, "It sounds like you've got a score to settle!")
            .then { Quest.finish(it) }.openQueued()
    }

    fun cyreg(player: Player) {
        when (Quest.stage(player)) {
            Quest.STARTED -> {
                if (!Quest.hasWeapons(player)) {
                    player.newDialogue().npc(Quest.CYREG, "It doesn't look as if you've got the right weapons.").openQueued()
                    return
                }
                Quest.advance(player, Quest.STARTED, Quest.SPOKE_TO_BOATMAN)
                persuade(player, 0)
            }
            Quest.SPOKE_TO_BOATMAN -> persuade(player, 0)
            Quest.BOATMAN_AGREED -> boatRepair(player)
            else -> player.newDialogue().npc(Quest.CYREG, "My boat travels between Mort'ton and the Hollows.",
                "From the Hollows head north and look for an unusual tree.").options(
                "Tell me about the Myreque.", ::membersInfo, LEAVE, {}).openQueued()
        }
    }

    private val persuasion = listOf(
        "Their base is well hidden. I cannot reveal the directions to you." to PERSUADE_1,
        "They're resourceful folks. Their leader, Veliaf, looks after them well." to PERSUADE_2,
        "You don't know the losses they've suffered. Leave me be!" to PERSUADE_3,
        "There's death aplenty in this forsaken place. Why should I care about vigilantes?" to PERSUADE_4
    )

    private fun persuade(player: Player, index: Int) {
        val (speech, option) = persuasion[index]
        player.newDialogue().npc(Quest.CYREG, speech)
            .options(option, {
                if (index == persuasion.lastIndex) {
                    if (Quest.advance(it, Quest.SPOKE_TO_BOATMAN, Quest.BOATMAN_AGREED)) boatRepair(it)
                } else persuade(it, index + 1)
            }, "I just want to help them.", { membersInfo(it) }, LEAVE, {}).openQueued()
    }

    private fun membersInfo(player: Player) {
        player.newDialogue().npc(Quest.CYREG, "Veliaf Hurtz leads the Myreque. Ivan Strom is the youngest.",
            "Sani Piliu is their only female member. Polmafi Ferdygris used to be a scholar.",
            "Radigad Ponfit is a mercenary, and Harold Evans is a hot-headed young soldier.",
            "The Drakan family rules Morytania. The Myreque resist them.").openQueued()
    }

    private fun boatRepair(player: Player) {
        if (player.inventory.computeAmountForId(MortMyre.DRUID_POUCH) < 5) {
            player.newDialogue().npc(Quest.CYREG, "You'll be travelling through Mort Myre. Show me a druid pouch with at least five charges.").openQueued()
            return
        }
        if (player.inventory.computeAmountForId(Quest.PLANK) < 3) {
            player.newDialogue().npc(Quest.CYREG, "Bring three planks for the boat, and three more for the bridge.").openQueued()
            return
        }
        player.newDialogue().npc(Quest.CYREG, "Your pouch should protect you from ghasts. I need three planks for the boat.",
            "Take another three, steel nails and a hammer to repair the rope bridge.")
            .options(GIVE_PLANKS, {
                if (Quest.stage(it) == Quest.BOATMAN_AGREED &&
                    it.inventory.computeAmountForId(MortMyre.DRUID_POUCH) >= 5 &&
                    it.inventory.remove(Item(Quest.PLANK, 3))) {
                    Quest.advance(it, Quest.BOATMAN_AGREED, Quest.BOAT_REPAIRED)
                    it.newDialogue().npc(Quest.CYREG, "Take the boat when you're ready. Head north towards an unusual tree.").openQueued()
                }
            }, "Don't give any wooden planks to Cyreg.", {}).openQueued()
    }

    /**
     * The six documented Curpile questions, with their cache-era answer choices.
     *
     * @author lare96
     */
    data class Question(val text: String, val answers: List<String>, val correct: String)

    val questions = listOf(
        Question("Who is the youngest member of the Myreque?",
            listOf("Sani Piliu", "Ivan Strom", "Veliaf Hurtz", "Radigad Ponfit"), "Ivan Strom"),
        Question("Name the only female member of the Myreque.",
            listOf("Sani Piliu", "Santi Peliou", "Sani Peridou", "Sandi Pherimou"), "Sani Piliu"),
        Question("Who is the leader of the Myreque?",
            listOf("Sani Piliu", "Harold Evans", "Veliaf Hurtz", "Radigad Ponfit"), "Veliaf Hurtz"),
        Question("Who was previously a scholar?",
            listOf("Sani Piliu", "Harold Evans", "Radigad Ponfit", "Polmafi Ferdygris"), "Polmafi Ferdygris"),
        Question("What is the boatman's name?",
            listOf("Geof Paddleman", "Cyreg Paddlebone", "Gyrec Paddlehorn", "Cyreg Paddlehorn"), "Cyreg Paddlehorn"),
        Question("What family is rumoured to rule Morytania?",
            listOf("Drunken", "Drakan", "Draynor", "Praymore"), "Drakan")
    )

    fun curpile(player: Player) {
        when (Quest.stage(player)) {
            Quest.FOUND_GUARD -> player.newDialogue().npc(Quest.CURPILE, "Hey, what are you doing here?")
                .options(HELP_GUARD, {
                    if (!Quest.hasWeapons(it)) {
                        it.newDialogue().npc(Quest.CURPILE, "You haven't brought the right weapons.").openQueued()
                    } else quiz(it, questions.shuffled().take(3), 0)
                }, "I'm lost.", {}, "I have to go.", {}).openQueued()
            else -> player.newDialogue().npc(Quest.CURPILE, "Leave me be. I'm guarding this place.").openQueued()
        }
    }

    private fun quiz(player: Player, remaining: List<Question>, correct: Int) {
        if (Quest.stage(player) != Quest.FOUND_GUARD) return
        if (remaining.isEmpty()) {
            if (correct == 3) {
                player.newDialogue().npc(Quest.CURPILE, "I believe you. I'll unlock the door for you.")
                    .then { Quest.advance(it, Quest.FOUND_GUARD, Quest.ANSWERED_QUESTIONS) }.openQueued()
            } else {
                player.newDialogue().npc(Quest.CURPILE, "Only $correct correct! Go on, get out of here!")
                    .then {
                        if (Quest.stage(it) == Quest.FOUND_GUARD && it.isAlive) {
                            it.damage(1)
                            Entrances.travel(it, Position(3522, 3285), delay = 3,
                                arrival = "Curpile knocks you out. You wake up in Mort'ton.")
                        }
                    }.openQueued()
            }
            return
        }
        val question = remaining.first()
        val options = (question.answers + "Don't know!").map { answer ->
            DialogueOption(answer) { quiz(it, remaining.drop(1), correct + if (answer == question.correct) 1 else 0) }
        }
        player.newDialogue().npc(Quest.CURPILE, question.text).options(options).title(question.text).openQueued()
    }

    fun veliaf(player: Player) {
        when (Quest.stage(player)) {
            Quest.UNDERGROUND -> player.newDialogue().npc(Quest.VELIAF, "How did you get in here?",
                "It's good of you to bring us weapons. Introduce yourself to the others, then we'll talk.")
                .then { Quest.advance(it, Quest.UNDERGROUND, Quest.MET_VELIAF) }.openQueued()
            Quest.MET_VELIAF -> when {
                !Quest.metEveryone(player) -> player.newDialogue().npc(Quest.VELIAF, "Introduce yourself to the other five members first.").openQueued()
                !Quest.hasWeapons(player) -> player.newDialogue().npc(Quest.VELIAF, "We need all six steel weapons in your inventory.").openQueued()
                else -> player.newDialogue().npc(Quest.VELIAF, "These weapons look great! Many thanks.")
                    .then {
                        if (Quest.stage(it) == Quest.MET_VELIAF && Quest.metEveryone(it) &&
                            it.inventory.removeAll(Quest.weapons) &&
                            Quest.advance(it, Quest.MET_VELIAF, Quest.WEAPONS_DELIVERED)) MyrequeScene.ambush(it)
                    }.openQueued()
            }
            Quest.WEAPONS_DELIVERED -> MyrequeScene.ambush(player)
            Quest.AMBUSH -> player.sendMessage("Veliaf is busy. The hellhound is still a threat.")
            Quest.SAVED_MYREQUE -> player.newDialogue().npc(Quest.VELIAF, "Vanstrom killed Sani and Harold. That beast would have killed us all if it weren't for you.",
                "Now perhaps you can understand why we fight for our freedom.")
                .options(EXIT, {
                    it.newDialogue().npc(Quest.VELIAF, "Follow the main corridor towards the inn basement. Search the wall to reveal a door.",
                        "Climb the ladder in the basement to emerge behind the Hair of the Dog tavern.")
                        .then { Quest.advance(it, Quest.SAVED_MYREQUE, Quest.TOLD_EXIT) }.openQueued()
                }, LEAVE, {}).openQueued()
            else -> player.newDialogue().npc(Quest.VELIAF, "The Myreque are fighting for the freedom of Morytania.").openQueued()
        }
    }

    private val introductions = mapOf(
        Quest.SANI to "I'm Sani Piliu. Vampires killed my family when I was a child.",
        Quest.HAROLD to "Well met! I'm Harold Evans. I trained in the militia.",
        Quest.RADIGAD to "I'm Radigad Ponfit, a mercenary from Asgarnia.",
        Quest.POLMAFI to "I'm Polmafi Ferdygris. I was a scholar before joining the Myreque.",
        Quest.IVAN to "I'm Ivan Strom. One day I hope to be a priest."
    )

    fun member(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, introductions.getValue(npc.id),
            "We're all determined to resist the Drakans.").then { Quest.introduce(it, npc.id) }.openQueued()
    }
}
