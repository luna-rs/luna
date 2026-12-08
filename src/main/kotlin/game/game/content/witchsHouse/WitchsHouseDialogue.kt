package game.content.witchsHouse

import game.content.witchsHouse.WitchsHouse as Quest
import game.player.book.BookInterface
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression

/**
 * The boy's request and the return of his ball.
 *
 * @author lare96
 */
object WitchsHouseDialogue {
    const val ASK = "What's the matter?"
    const val ACCEPT = "I'll see what I can do."

    fun talk(player: Player, boy: Npc) {
        val chat = player.newDialogue()
        when {
            Quest.stage(player) == 0 -> chat.player("Hello there.")
                .text("The boy is sobbing.")
                .options(ASK, { listener ->
                    listener.newDialogue().npc(Quest.BOY, Expression.SAD, "I kicked my ball over the hedge!",
                        "The witch locked it in her garden shed.", "Can you get it back for me?")
                        .options(ACCEPT, {
                            if (near(it, boy) && Quest.stage(it) == 0) {
                                Quest.advance(it, Quest.STARTED)
                                it.newDialogue().npc(Quest.BOY, "Thank you!").open()
                            }
                        }, "Get it back yourself.", { it.newDialogue().npc(Quest.BOY, "You're mean!").open() })
                        .open()
                }, "I'll leave you alone.", {})
            Quest.stage(player) == Quest.COMPLETE -> chat.npc(Quest.BOY, "Thanks for getting my ball back!")
            Quest.stage(player) == Quest.DEFEATED && player.inventory.contains(Quest.BALL) ->
                chat.player("I've got your ball. It was harder to get than I expected!")
                    .text("You hand the ball to the boy.")
                    .npc(Quest.BOY, "Thank you so much!")
                    .then { if (near(it, boy)) Quest.finish(it) }
            else -> chat.npc(Quest.BOY, "Have you found my ball yet?", "It's in the witch's garden shed.")
        }
        chat.open()
    }

    private fun near(player: Player, boy: Npc) = player.isAlive && boy.state == EntityState.ACTIVE &&
        player.position.isWithinDistance(boy.position, 4)
}

/**
 * The diary gives the clues to the mouse harness and the fountain's hidden compartment.
 *
 * @author lare96
 */
class WitchsDiary : BookInterface("Witch's Diary", listOf(
    listOf(
        "@red@2nd of Pentember\n\nThe Experiment is growing.\nIt likes a mixture of fungus,\ntar and clay.",
        "@red@3rd of Pentember\n\nI've moved the Experiment\ninto the wooden shed. It was\ndoing too much damage inside."
    ),
    listOf(
        "@red@4th of Pentember\n\nSausages for dinner tonight!\n\n@red@5th of Pentember\n\nProfessor Oddenstein fitted a\nsecurity system in the cellar.",
        "@red@6th of Pentember\n\nI've asked the professor to\nsecure the back garden too."
    ),
    listOf(
        "@red@7th of Pentember\n\nThat boy keeps kicking his ball\ninto my garden. Next time I'll\nlock it away in the shed.",
        "@red@8th of Pentember\n\nI lure the mouse out of its hole\nand fit the curved piece of\nmetal to its harness. When it\nruns back, the door unlocks."
    ),
    listOf(
        "I have hidden the shed key in\na secret compartment in the\ngarden fountain.",
        "@red@9th of Pentember\n\nStill no name for the Experiment.\nPerhaps Fritz, or Lucy."
    )
))
