package game.content.gardenOfTranquillity

import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import game.content.gardenOfTranquillity.Garden as Q
import io.luna.game.model.Position

/**
 * The royal commission, Draynor diplomacy test, monastery and return to the palace.
 *
 * @author lare96
 */
object GardenStory {
    const val ACCEPT = "I'll grow the garden for you."
    const val CHARM = "Charm: Imagine how happy the Queen will be."
    const val WELL = "I threw the ring down a well."
    const val INVITATION = "The Queen has a surprise for you."
    const val SUPPLIES = "I need another list or trolley."

    fun queen(p: Player) {
        val stage = Q.stage(p)
        val d = p.newDialogue()
        when {
            stage == 0 && !Q.canStart(p) -> d.npc(Q.QUEEN, "I need a gardener with level 25 Farming who has completed Creature of Fenkenstrain.").open()
            stage == 0 -> d.npc(Q.QUEEN, "Roald spends all day listening to petitions. I want him to have a place where nobody wants anything from him.",
                "Could you turn these weeds into a garden? Keep it a secret from my husband.")
                .options(ACCEPT, { visitor ->
                    if (Q.stage(visitor) == 0 && Q.canStart(visitor) && Q.give(visitor, Q.LIST)) {
                        Q.advance(visitor, 0, 10)
                        visitor.newDialogue().npc(Q.QUEEN, "Take my list to the Wise Old Man in Draynor. You'll need his lessons in persuasion.").open()
                    }
                }, "I'm busy just now.", {}).open()
            stage == Q.COMPLETE -> d.npc(Q.QUEEN, "His Majesty asks after the White Tree every morning. You may pick its fruit.").open()
            stage == Q.RETURN -> d.npc(Q.QUEEN, "Roald has already asked for a bench beside the tree. You've given us a little peace. Take these for your own garden.")
                .then { Q.finish(it) }.open()
            stage == Q.INVITE -> d.npc(Q.QUEEN, "Hurry! Fetch Roald from the throne room. Keep the surprise to yourself.").open()
            Q.ready(p) -> d.npc(Q.QUEEN, "Every flower in bloom and both statues standing! Bring the King from the throne room.")
                .then { Q.advance(it, 40, Q.INVITE) }.open()
            else -> d.npc(Q.QUEEN, if (stage < 40) "Seek the Wise Old Man in Draynor. Show him my list."
                else "Check your list. Use the trolley on the statues in Falador and Lumbridge. Push them north and into the palace.")
                .options(SUPPLIES, { visitor ->
                    if (Q.stage(visitor) in 10..40) {
                        Q.give(visitor, Q.LIST)
                        if (Q.stage(visitor) == 40) Q.give(visitor, Q.TROLLEY)
                    }
                }, "I'll get to work.", {}).open()
        }
    }

    /**
 * Three possible responses to a request for help, with one tactful choice.
 *
 * @author lare96
 */
    class Question(val prompt: String, val choices: List<String>, val answer: Int)

    val questions = listOf(
        Question("A strange old man offers you a gift. How do you reply?",
            listOf("What's it worth?", "Thank you. What brought you here?", "Keep it."), 1),
        Question("A friend has ruined your dinner. What do you say?",
            listOf("Shall we cook something together?", "You owe me a meal.", "I never liked you."), 0),
        Question("The guard refuses to let you pass. What now?",
            listOf("Out of my way!", "Who could grant me permission?", "I'll climb over."), 1),
        Question("A starving traveller asks for bread.",
            listOf("Buy your own.", "I got here first.", "I have enough to share."), 2),
        Question("Your host keeps talking about his prized cabbages.",
            listOf("Spare me.", "I hate cabbage.", "How do you keep the pests away?"), 2),
        Question("A merchant asks too much for a seed.",
            listOf("You're a thief.", "I'll take it anyway.", "Could I help with a chore in exchange?"), 2),
        Question("A king asks what makes a good ruler.",
            listOf("Listening to the people.", "A bigger crown.", "More taxes."), 0)
    )

    fun wise(p: Player) {
        val d = p.newDialogue()
        when {
            Q.stage(p) < 10 -> d.npc(Q.WISE, "Somebody ought to do something about that palace garden.").open()
            Q.value(p, 966) == 1 -> d.npc(Q.WISE, "Try fishing in the Edgeville well. Rings catch on hooks too.").open()
            Q.stage(p) >= 40 -> {
                Q.give(p, Q.RING)
                d.npc(Q.WISE, "Wear the ring when you ask for a favour. A charm is only a nudge, never a command.").open()
            }
            Q.LIST !in p.inventory -> d.npc(Q.WISE, "Bring Ellamaria's list so I know whom you must convince.").open()
            4202 !in p.inventory -> {
                if (Q.owns(p, 4202)) d.npc(Q.WISE, "Bring your ring of charos in your pack.").open()
                else if (Q.give(p, 4202)) d.npc(Q.WISE, "This old ring belonged to Charos. Bring it back to me and we'll see if you can use it.").open()
            }
            else -> d.npc(Q.WISE, "Charos understood people. Let's see if you do. Answer at least four of my seven questions wisely.")
                .then { quiz(it, 0, 0) }.open()
        }
    }

    private fun quiz(p: Player, index: Int, score: Int) {
        if (Q.stage(p) != 10 || 4202 !in p.inventory) return
        if (index == questions.size) {
            if (score < 4) {
                p.newDialogue().npc(Q.WISE, "You're trying to win arguments. Try winning friends instead. We can start again.").open()
            } else if (Q.exchange(p, listOf(Item(4202)), Item(Q.RING))) {
                Q.advance(p, 10, 40)
                p.newDialogue().npc(Q.WISE, "The ring has awakened. Wear it to charm the gardeners. Ask Ellamaria for a trolley, too.").open()
            }
            return
        }
        val q = questions[index]
        fun answer(choice: Int) = { who: Player -> quiz(who, index + 1, score + if (choice == q.answer) 1 else 0) }
        p.newDialogue().npc(Q.WISE, q.prompt)
            .options(q.choices[0], answer(0), q.choices[1], answer(1), q.choices[2], answer(2)).open()
    }

    fun althric(p: Player) {
        val d = p.newDialogue()
        when {
            Q.stage(p) != 40 -> d.npc(2588, "The roses are especially fragrant today.").open()
            Q.value(p, 977) == 2 -> d.npc(2588, "Take a seed from each colour of rose.").open()
            Q.RING in p.equipment -> d.npc(2588, "Do you presume to charm me?")
                .options(CHARM, { visitor ->
                    if (Q.RING in visitor.equipment && Q.value(visitor, 977) == 0) Q.set(visitor, 977, 1)
                    visitor.newDialogue().npc(2588, "That ring is corrupt. Throw it into the well in Edgeville before you come back!").open()
                }, "No, Brother.", {}).open()
            Q.value(p, 977) == 1 && Q.value(p, 966) == 1 -> d.npc(2588, "Where is the ring?")
                .options(WELL, { visitor ->
                    if (Q.value(visitor, 966) == 1) Q.set(visitor, 977, 2)
                    visitor.newDialogue().npc(2588, "Then take a seed from each of the three rose bushes.").open()
                }, "I'll come back later.", {}).open()
            else -> d.npc(2588, "I will not part with these roses for a stranger wearing a false smile.").open()
        }
    }

    fun roald(p: Player): Boolean {
        if (Q.stage(p) != Q.INVITE) return false
        p.newDialogue().npc(648, "More petitions? I had hoped for a quiet walk.")
            .options(INVITATION, { guest ->
                if (Q.stage(guest) != Q.INVITE || !Q.ready(guest)) return@options
                guest.newDialogue().npc(648, "Very well. Lead the way.")
                    .then {
                        it.move(Position(3228, 3479))
                        it.newDialogue().npc(Q.QUEEN, "Surprise! A garden of your very own.")
                            .npc(648, "But I thought we had agreed on a new practice ground...")
                            .npc(Q.QUEEN, "Roald. Look at the White Tree.")
                            .npc(648, "Oh! Just like the one my father used to sit beneath. Come, let's stay a while.")
                            .then { visitor -> Q.advance(visitor, Q.INVITE, Q.RETURN) }.open()
                    }.open()
            }, "I'll come back later.", {}).open()
        return true
    }
}
