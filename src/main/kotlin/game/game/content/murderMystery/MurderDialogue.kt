package game.content.murderMystery

import game.content.fremennikTrials.FremennikTrials
import game.content.fremennikTrials.ManniTrial
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Runs the guard's investigation, suspect and witness interviews, and the accusation.
 *
 * @author lare96
 */
object MurderDialogue {
    const val ACCEPT = "Sure, I'll help."
    const val ACCUSE = "I know who did it!"
    const val ASK_SALES = "Who did you sell poison to at the house?"
    const val ASK_POISON = "Why did you buy poison the other day?"
    private const val HELP = "What should I be doing to help?"
    private const val HOW = "How did Lord Sinclair die?"
    private const val BLAME = "Who do you think is responsible?"
    private const val ALIBI = "Where were you when the murder happened?"
    private const val ASK_THREAD = "Do you recognise this thread?"
    private const val NOISE = "Did you hear anything suspicious?"
    private const val WITNESS_POISON = "Do you know why they bought poison?"
    private const val POT = "I found this pot at the murder scene."
    private const val BUY = "Can I buy some poison?"
    private const val PRODUCT = "What is Patented Multi Purpose Poison?"

    fun guard(player: Player) {
        val id = MurderMystery.GUARD
        when (MurderMystery.stage(player)) {
            0 -> player.newDialogue().npc(id, "Lord Sinclair has been murdered at his mansion.",
                "We have no idea who did it. Could you help us investigate?")
                .options(ACCEPT, {
                    MurderMystery.start(it)
                    help(it)
                }, "You should do your own dirty work.", {
                    it.newDialogue().npc(id, "Then leave the investigation to the guards.").open()
                }).open()
            MurderMystery.STARTED -> player.newDialogue().npc(id, "How is the investigation going?")
                .options(HELP, ::help, HOW, {
                    it.newDialogue().npc(id, "Mary found him in the study in the east wing.",
                        "The door was locked from inside. There was a dagger and an odd smell.").open()
                }, ACCUSE, ::accuse).open()
            MurderMystery.COMPLETE -> player.newDialogue().npc(id,
                "Excellent work. The culprit is under guard until the trial.").open()
        }
    }

    private fun help(player: Player) {
        player.newDialogue().npc(MurderMystery.GUARD, "Look around the study and speak to the people here.",
            "Examine anything that might tell you who was responsible.").open()
    }

    private fun accuse(player: Player) {
        val id = MurderMystery.GUARD
        val suspect = MurderMystery.culprit(player) ?: return
        if (MurderMystery.hasProof(player)) {
            player.newDialogue().npc(id, "You have enough evidence? Let's hear it.")
                .player("Nobody heard the guard dog bark or heard a struggle.",
                    "I think the dagger was meant to mislead us.")
                .player("The thread on the window matches ${suspect.displayName}'s clothes.",
                    "The ${suspect.location} shows the poison wasn't used as claimed.")
                .player("And ${suspect.displayName}'s fingerprints match those on the dagger.")
                .npc(id, "That is conclusive. We'll keep ${suspect.displayName} here under guard until the trial.")
                .npc(id, "I'll take the evidence. Please accept this reward from the family.")
                .then(MurderMystery::finish).open()
            return
        }

        val partial = mutableListOf<DialogueOption>()
        if (MurderMystery.foundThread(player)) partial += DialogueOption("I found coloured thread.") {
            it.newDialogue().npc(id, "The servants wear black. That narrows it down, but I need more proof.").open()
        }
        if (MurderMystery.matchedPrint(player)) partial += DialogueOption("I matched the fingerprints.") {
            it.newDialogue().npc(id, "That's clever work, but I can't arrest someone on that alone.").open()
        }
        if (MurderMystery.poisonProgress(player) == MurderMystery.POISON_DISPROVED) {
            partial += DialogueOption("I can prove someone lied about the poison.") {
                it.newDialogue().npc(id, "That's a good lead. Find more evidence before we close the case.").open()
            }
        }
        if (partial.isNotEmpty()) {
            partial += DialogueOption("I'll keep investigating.") {}
            player.newDialogue().npc(id, "What proof have you found?").options(partial).open()
        } else {
            player.newDialogue().npc(id, "Who do you suspect?")
                .options("An intruder.", {
                    it.newDialogue().npc(id, "That was our first thought, but nothing appears to be missing.").open()
                }, "The butler.", ::needProof, "One of the servants.", ::needProof,
                    "One of the family.", ::nameSuspect).open()
        }
    }

    private fun nameSuspect(player: Player) {
        val id = MurderMystery.GUARD
        player.newDialogue().npc(id, "Which one?")
            .options("One of the women.", { chooseSuspect(it, listOf(Sinclair.ANNA, Sinclair.CAROL, Sinclair.ELIZABETH)) },
                "One of the men.", { chooseSuspect(it, listOf(Sinclair.BOB, Sinclair.DAVID, Sinclair.FRANK)) }).open()
    }

    private fun chooseSuspect(player: Player, suspects: List<Sinclair>) {
        player.newDialogue().npc(MurderMystery.GUARD, "Tell me who you suspect.")
            .options(suspects.map { DialogueOption(it.displayName, ::needProof) }).open()
    }

    private fun needProof(player: Player) {
        player.newDialogue().npc(MurderMystery.GUARD,
            "I'll need proof before I can arrest anyone. Come back when you have evidence.").open()
    }

    fun salesman(player: Player) {
        val id = MurderMystery.SALESMAN
        if (!MurderMystery.investigating(player) && FremennikTrials.active(player)) {
            ManniTrial.salesman(player)
            return
        }
        when (MurderMystery.stage(player)) {
            0 -> player.newDialogue().npc(id, "I'm afraid I'm all sold out of poison.").open()
            MurderMystery.STARTED -> {
                val options = mutableListOf(
                    DialogueOption(PRODUCT) {
                        it.newDialogue().npc(id, "My Patented Multi Purpose Poison is an exterminator and cleaner.",
                            "It also polishes metal and helps unblock drains.").open()
                    },
                    DialogueOption(ASK_SALES) {
                        it.newDialogue().npc(id, "Anna, Bob, Carol, David, Elizabeth and Frank all bought a bottle.",
                            "They bought the last of my stock!")
                            .then { p -> MurderMystery.recordPoisonProgress(p, MurderMystery.SALESMAN_INTERVIEWED) }
                            .openQueued()
                    },
                    DialogueOption(BUY) { it.newDialogue().npc(id, "Sorry, I'm completely sold out.").open() }
                )
                if (player.inventory.contains(MurderEvidence.POISON_POT)) options += DialogueOption(POT) {
                    it.newDialogue().npc(id, "That's the smell of my Patented Multi Purpose Poison.",
                        "The label clearly says it should never be swallowed.").open()
                }
                ManniTrial.kegOffer(player)?.let(options::add)
                player.newDialogue().npc(id, "There was a murder at the Sinclair house?",
                    "I was there only the other day. They bought the last of my poison!")
                    .options(options).open()
            }
            MurderMystery.COMPLETE -> player.newDialogue().npc(id, "I hear you solved the Sinclair murder!").open()
        }
    }

    fun suspect(player: Player, suspect: Sinclair) {
        val id = suspect.npcId
        if (!MurderMystery.investigating(player)) {
            if (MurderMystery.stage(player) == 0) player.sendMessage("${suspect.displayName} ignores you.")
            else player.newDialogue().npc(id, "I hear you solved the murder.").open()
            return
        }
        val options = mutableListOf(
            DialogueOption(BLAME) { it.newDialogue().npc(id, blame(suspect)).open() },
            DialogueOption(ALIBI) { it.newDialogue().npc(id, suspect.alibi).open() }
        )
        if (MurderMystery.foundThread(player)) options += DialogueOption(ASK_THREAD) {
            val answer = if (it.inventory.contains(suspect.thread))
                "It looks like the same material as my clothes." else "Thread like that is quite common."
            it.newDialogue().npc(id, answer).open()
        }
        if (MurderMystery.poisonProgress(player) >= MurderMystery.SALESMAN_INTERVIEWED) {
            options += DialogueOption(ASK_POISON) {
                it.newDialogue().npc(id, suspect.poisonClaim)
                    .then { p ->
                        if (MurderMystery.culprit(p) == suspect) {
                            MurderMystery.recordPoisonProgress(p, MurderMystery.SUSPECT_INTERVIEWED)
                        }
                    }.openQueued()
            }
        }
        player.newDialogue().npc(id, "What do you want to know about the investigation?").options(options).open()
    }

    private fun blame(suspect: Sinclair): String = when (suspect) {
        Sinclair.ANNA -> "It was clearly an intruder. If it wasn't, I'd blame one of the servants."
        Sinclair.BOB -> "Try the poison salesman. He was on his way to Seers' Village."
        Sinclair.CAROL -> "It's very convenient that you arrived so soon after it happened. Maybe it was you."
        Sinclair.DAVID -> "There was a man selling poison here. He headed towards the tavern in Seers' Village."
        Sinclair.ELIZABETH -> "It could have been anyone. My father had been asking for it for years."
        Sinclair.FRANK -> "I don't know. How long does it take before an inheritance comes through?"
    }

    fun witness(player: Player, id: Int) {
        if (!MurderMystery.investigating(player)) {
            val reply = if (MurderMystery.stage(player) == 0) "The household is in mourning." else
                "Thank you for helping solve the murder."
            player.newDialogue().npc(id, reply).open()
            return
        }
        val (suspect, motive, alibi) = when (id) {
            806 -> Triple(Sinclair.FRANK, "Bob argued with Lord Sinclair about missing silverware.",
                "I was asleep in the servants' quarters.")
            807 -> Triple(Sinclair.DAVID, "Carol argued with Lord Sinclair about stolen books.",
                "I was at the inn. The guards were already here when I got back.")
            808 -> Triple(Sinclair.ELIZABETH, "I heard David threaten his father during an argument.",
                "I helped prepare dinner. Mary took it to the study and found the body.")
            809 -> Triple(Sinclair.CAROL, "Elizabeth argued with her father about a stolen silver needle.",
                "I was in the kitchen with Hobbes and Mary.")
            810 -> Triple(Sinclair.ANNA, "Frank had a big argument with his father by the beehive.",
                "I was with Hobbes and Louisa. I found the body when I took dinner to the study.")
            else -> Triple(Sinclair.BOB, "Anna argued with Lord Sinclair after she wrecked the garden.",
                "I was by my shed.")
        }
        val options = mutableListOf(
            DialogueOption(BLAME) { it.newDialogue().npc(id, motive).open() },
            DialogueOption(ALIBI) { it.newDialogue().npc(id, alibi).open() },
            DialogueOption(NOISE) {
                val reply = if (id == 807) "I was too far away to hear the dog."
                            else "I don't remember hearing a struggle or the dog barking."
                it.newDialogue().npc(id, reply).open()
            }
        )
        if (MurderMystery.poisonProgress(player) >= MurderMystery.SALESMAN_INTERVIEWED) {
            options += DialogueOption(WITNESS_POISON) {
                it.newDialogue().npc(id, "Ask ${suspect.displayName} about the ${suspect.location}.").open()
            }
        }
        player.newDialogue().npc(id, "How can I help?").options(options).open()
    }

    fun gossip(player: Player) {
        val id = 813
        val dialogue = player.newDialogue()
        when (MurderMystery.stage(player)) {
            0 -> dialogue.npc(id, "There's some kind of commotion at Sinclair Mansion.")
            MurderMystery.STARTED -> dialogue.npc(id, "I'm afraid I'm hardly surprised. What would you like to know?")
                .options("Tell me about the Sinclairs.", {
                    it.newDialogue().npc(id, "Lord Sinclair was well thought of around here.",
                        "His children were furious when he gave up the old castle for the knights.").open()
                }, "Who do you think did it?", {
                    it.newDialogue().npc(id, "Wouldn't the guard dog have barked at an intruder?",
                        "I'd look closer to home.").open()
                }, "Can you give me a hint?", {
                    it.newDialogue().npc(id, "My father was a guard. He said everyone's fingerprints are different.",
                        "Dust a shiny surface with fine powder to make the prints visible.")
                        .npc(id, "A piece of sticky paper will lift the print so you can compare it.").open()
                })
            MurderMystery.COMPLETE -> dialogue.npc(id, "I heard you solved the murder!")
        }
        dialogue.open()
    }
}
