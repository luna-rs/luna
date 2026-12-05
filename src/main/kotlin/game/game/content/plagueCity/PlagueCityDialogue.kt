package game.content.plagueCity

import api.predef.ext.*
import game.content.plagueCity.PlagueCity as Quest
import game.content.plagueCity.PlagueCity.cellUnlocked
import game.content.plagueCity.PlagueCity.questPipeUsed
import game.content.plagueCity.PlagueCity.warrantShown
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * The conversations that lead from Edmond's garden to Elena's rescue.
 *
 * @author lare96
 */
object PlagueCityDialogue {
    const val ASK_ELENA = "What happened to her?"
    const val ACCEPT = "Can I help find her?"
    const val ASK_JETHICK = "I'm looking for a woman from East Ardougne."
    const val ASK_MOURNER = "I think someone's being held inside."
    const val ASK_CLERK = "I need permission to enter a plague house."
    const val URGENT = "This is urgent!"
    const val INSIST = "This is really important."
    const val ASK_RECIPE = "Do you know what is in the cure?"
    const val ASK_WARRANT = "The mourners won't listen to me."
    const val REPLACE_SCROLL = "Could I have another copy of the scroll?"
    private const val GOODBYE = "I'll come back later."

    fun edmond(player: Player, npc: Npc, waterAlreadyPoured: Int) {
        val stage = Quest.stage(player)
        val below = npc.id == Quest.EDMOND_SEWER
        if (below != (stage in Quest.DUG..Quest.TIED)) return
        val chat = player.newDialogue()
        when (stage) {
            0 -> chat.npc(Quest.EDMOND, "My daughter Elena has gone missing.", "I pray she's still alive.")
                .options(ASK_ELENA, {
                    it.newDialogue().npc(Quest.EDMOND, "She went to West Ardougne to help the plague victims.",
                        "She said she'd be home in a few days, but it's been weeks.")
                        .options(ACCEPT, { p ->
                            p.newDialogue().npc(Quest.EDMOND, "My wife Alrena can make you a gas mask.",
                                "Bring her dwellberries from McGrubor's Wood.")
                                .then { if (near(it, npc)) Quest.advance(it, 0, Quest.STARTED) }.open()
                        }, GOODBYE, {}).open()
                }, GOODBYE, {})
            Quest.STARTED -> chat.npc(Quest.EDMOND, "Take the dwellberries to my wife, Alrena.")
            Quest.MASK_MADE -> chat.npc(Quest.EDMOND, "The sewer below my garden leads into West Ardougne.",
                    "Soften the ground with four buckets of water, then dig.")
                .then { if (near(it, npc)) Quest.advance(it, stage, Quest.SOFTENING + waterAlreadyPoured.coerceIn(0, 4)) }
            in Quest.SOFTENING..Quest.SOFTENED -> chat.npc(Quest.EDMOND,
                "Soften the garden soil with water before trying to dig.")
            Quest.DUG -> chat.npc(Quest.EDMOND, "Tie a rope to the grill at the far end of the sewer.",
                "Come back here and I'll help you pull it free.")
            Quest.TIED -> chat.npc(Quest.EDMOND, "Give me that end of the rope.")
                .text("You both pull. The grill comes away with a clunk.")
                .npc(Quest.EDMOND, "Wear your gas mask when you climb through the pipe.",
                    "Look for Jethick near the manhole. Take Elena's picture.")
                .then {
                    if (near(it, npc) && Quest.advance(it, stage, Quest.PIPE_OPEN)) Quest.refreshScene(it)
                }
            Quest.RESCUED -> chat.npc(Quest.EDMOND, "Elena got home safely. Thank you for bringing her back!",
                    "Take this magic scroll. It may be of more use to you.")
                .then { if (near(it, npc)) Quest.finish(it) }
            Quest.COMPLETE, Quest.SCROLL_READ -> chat.npc(Quest.EDMOND, "Thank you again for bringing Elena home.")
                .also {
                    if (stage == Quest.COMPLETE && !Quest.owned(player, Quest.SCROLL)) {
                        it.options(REPLACE_SCROLL, { p ->
                            if (near(p, npc) && Quest.stage(p) == stage && Quest.give(p, Quest.SCROLL)) {
                                p.sendMessage("Edmond gives you another copy of the scroll.")
                            }
                        }, GOODBYE, {})
                    }
                }
            else -> chat.npc(Quest.EDMOND, "Have you found Elena yet? I hope she's safe.")
        }
        chat.open()
    }

    fun alrena(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        when {
            stage == 0 -> dialogue.npc(npc.id, "I'm worried about my daughter. Have you spoken to Edmond?")
            stage == Quest.STARTED && !player.inventory.contains(Quest.BERRIES) ->
                dialogue.npc(npc.id, "Bring me dwellberries so I can finish your gas mask.",
                    "You can find some in McGrubor's Wood.")
            stage == Quest.STARTED -> dialogue.npc(npc.id, "I'll grind the dwellberries into a paste for the mask.")
                .then {
                    if (near(it, npc) && Quest.stage(it) == stage &&
                        it.inventory.remove(Item(Quest.BERRIES))) {
                        if (!Quest.owned(it, Quest.MASK)) it.inventory.add(Item(Quest.MASK))
                        Quest.advance(it, stage, Quest.MASK_MADE)
                        it.newDialogue().npc(npc.id, "Wear it when you go looking for Elena.",
                            "I'll leave a spare in my cupboard in case you lose it.").open()
                    }
                }
            stage < Quest.RESCUED -> dialogue.npc(npc.id, "If you lose the mask, look in my cupboard.")
            else -> dialogue.npc(npc.id, "Thank you for bringing Elena home safely.")
        }
        dialogue.open()
    }

    fun jethick(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val chat = player.newDialogue().npc(npc.id, "We don't get many newcomers around here.")
        if (stage == Quest.PICTURE_SHOWN || (stage == Quest.PIPE_OPEN && player.questPipeUsed)) {
            chat.options(ASK_JETHICK, {
                if (!near(it, npc) || Quest.stage(it) != stage) return@options
                if (stage == Quest.PIPE_OPEN && !it.inventory.contains(Quest.PICTURE)) {
                    it.newDialogue().npc(npc.id, "Have you got a picture? I might recognise her face.").open()
                    return@options
                }
                it.newDialogue().npc(npc.id, "I know her. Elena was staying with the Rehnisons.",
                    "They live in a timber house at the north end of town.")
                    .npc(npc.id, "Would you take their book back for me?")
                    .then { p ->
                        if (near(p, npc) && Quest.stage(p) == stage) {
                            Quest.advance(p, Quest.PIPE_OPEN, Quest.PICTURE_SHOWN)
                            if (Quest.give(p, Quest.BOOK)) p.sendMessage("Jethick gives you a book about turnips.")
                        }
                    }.open()
            }, GOODBYE, {})
        }
        chat.open()
    }

    fun rehnison(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val chat = player.newDialogue()
        if (stage == Quest.BOOK_RETURNED || stage == Quest.FAMILY_TOLD) {
            chat.npc(npc.id, "Elena stayed with us, but some men grabbed her before she left.",
                "Our daughter Milli saw it happen. She's upstairs.")
                .then { if (near(it, npc)) Quest.advance(it, stage, Quest.FAMILY_TOLD) }
        } else {
            chat.npc(npc.id, if (stage >= Quest.RESCUED) "We're glad Elena is safe."
                             else if (stage > Quest.FAMILY_TOLD) "Have you found Elena yet?"
                             else "Can I help you with something?")
        }
        chat.open()
    }

    fun milli(player: Player, npc: Npc) {
        if (Quest.stage(player) != Quest.FAMILY_TOLD) {
            player.sendMessage("Milli has nothing to add.")
            return
        }
        player.newDialogue().npc(npc.id, "Men jumped out and put a sack over Elena's head.",
            "They dragged her into the windowless house in the southeast.")
            .then { if (near(it, npc)) Quest.advance(it, Quest.FAMILY_TOLD, Quest.MILLI_TOLD) }.open()
    }

    fun mourner(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val chat = player.newDialogue().npc(npc.id, "The black cross marks a house touched by the plague.")
        if (stage == Quest.MILLI_TOLD) {
            chat.options(ASK_MOURNER, {
                it.newDialogue().npc(npc.id, "If you want clearance, ask the Head Mourner or Bravek,",
                     "the city warder at the Civic Office.")
                    .then { p -> if (near(p, npc)) Quest.advance(p, stage, Quest.MOURNER_TOLD) }.open()
            }, GOODBYE, {})
        }
        chat.open()
    }

    fun clerk(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val chat = player.newDialogue().npc(npc.id, "Welcome to the Civic Office of West Ardougne.")
        if (stage == Quest.MOURNER_TOLD) {
            chat.options(ASK_CLERK, {
                it.newDialogue().npc(npc.id, "The mourners deal with that. Bravek asked not to be disturbed.")
                    .options(URGENT, { p ->
                        p.newDialogue().npc(npc.id, "All right. Bravek will see you, but keep it short.")
                            .then { if (near(it, npc)) Quest.advance(it, stage, Quest.CLERK_TOLD) }.open()
                    }, GOODBYE, {}).open()
            }, GOODBYE, {})
        }
        chat.open()
    }

    fun bravek(player: Player, npc: Npc, cureSlot: Int? = null) {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.CLERK_TOLD -> chat.npc(npc.id, "My head hurts. Come back another day.")
                .options(INSIST, {
                    it.newDialogue().npc(npc.id, "I drank too much last night. My herbalist is ill,",
                        "and she makes the only cure that helps.")
                        .options(ASK_RECIPE, { p ->
                            p.newDialogue().npc(npc.id, "She scribbled the recipe down somewhere. Ah, here it is.")
                                .then {
                                    if (near(it, npc) && Quest.stage(it) == Quest.CLERK_TOLD &&
                                        (Quest.owned(it, Quest.NOTE) || Quest.give(it, Quest.NOTE))) {
                                        Quest.advance(it, Quest.CLERK_TOLD, Quest.RECIPE_GIVEN)
                                    }
                                }.open()
                        }, GOODBYE, {}).open()
                }, GOODBYE, {})
            Quest.RECIPE_GIVEN -> {
                if (!player.inventory.contains(Quest.CURE)) {
                    if (Quest.give(player, Quest.NOTE)) player.sendMessage("Bravek gives you the recipe again.")
                    chat.npc(npc.id, "My head is still pounding. Have you made that cure?")
                } else {
                    chat.player("Try this hangover cure.").then {
                        if (!near(it, npc) || Quest.stage(it) != Quest.RECIPE_GIVEN) return@then
                        val cure = Item(Quest.CURE)
                        val removed = if (cureSlot == null) it.inventory.remove(cure)
                                      else it.inventory.remove(cureSlot, cure)
                        if (removed && Quest.advance(it, Quest.RECIPE_GIVEN, Quest.BRAVEK_CURED)) warrant(it, npc)
                    }
                }
            }
            Quest.BRAVEK_CURED -> {
                warrant(player, npc)
                return
            }
            else -> chat.npc(npc.id, "I'm busy at the moment.")
        }
        chat.open()
    }

    private fun warrant(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, "The mourners normally deal with the plague houses.")
            .options(ASK_WARRANT, {
                it.newDialogue().npc(npc.id, "Elena has helped our people.")
                    .npc(npc.id, "Take this warrant and show it to the mourner at the house.")
                    .then { p ->
                        if (near(p, npc) && Quest.stage(p) == Quest.BRAVEK_CURED && Quest.give(p, Quest.WARRANT)) {
                            p.sendMessage("Bravek gives you a warrant.")
                        }
                    }.open()
            }, GOODBYE, {}).open()
    }

    fun elena(player: Player, npc: Npc) {
        if (npc.id == Quest.ELENA_HOME) {
            if (Quest.stage(player) >= Quest.RESCUED) {
                player.newDialogue().npc(Quest.ELENA_HOME_PORTRAIT, "Thank you for getting me out of there.").open()
            }
            return
        }
        if (Quest.stage(player) != Quest.BRAVEK_CURED || !player.warrantShown || !player.cellUnlocked) {
            if (Quest.stage(player) < Quest.RESCUED) {
                player.newDialogue().npc(Quest.ELENA_CELL_PORTRAIT, "Please help me. They've hidden the key nearby.").open()
            }
            return
        }
        player.newDialogue().player("You're free to go. Use the manhole to get out of the city.")
            .npc(Quest.ELENA_CELL_PORTRAIT, "Thank you! I'll head home and tell my father what happened.")
            .then {
                if (near(it, npc) && Quest.advance(it, Quest.BRAVEK_CURED, Quest.RESCUED)) Quest.refreshScene(it)
            }.open()
    }

    private fun near(player: Player, npc: Npc) =
        player.isAlive && npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 3)
}
