package game.content.templeOfIkov

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.templeOfIkov.TempleOfIkov as Quest
import game.obj.entrances.Entrances
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Lucien, Winelda and the Guardians' dialogue, including their ordinary pendant and crossing services.
 *
 * @author lare96
 */
object IkovDialogue {
    const val HERO = "I'm a mighty hero!"
    const val ACCEPT = "That sounds like a laugh!"
    const val LUCIEN_PENDANT = "Could I have one of your pendants?"
    const val ASK_CROSSING = "Yes I do!"
    const val PAY_ROOTS = "I have twenty limpwurt roots."
    const val CROSS_LAVA = "Could you take me across the lava?"
    const val SEEK_STAFF = "I seek the Staff of Armadyl."
    const val EXPLAIN_LUCIEN = "Lucien will give me a grand reward for it!"
    const val BATH = "You're right, it's time for my yearly bath."
    const val HELP = "Ok! I'll help!"
    const val ARMADYL_PENDANT = "May I have an Armadyl pendant?"
    const val GIVE_STAFF = "Yes! Here it is."
    const val LIMPWURT_ROOTS = 225
    const val ROOT_FEE = 20

    val wineldaLanding = Position(2664, 9876)
    private var Player.ikovCrossingPaid by Attr.boolean().persist("ikov_crossing_paid")

    fun crossingPaid(player: Player): Boolean = player.ikovCrossingPaid || Quest.stage(player) >= Quest.WINELDA_PAID

    internal fun near(player: Player, npc: Npc): Boolean = player.isAlive && npc.isAlive &&
        npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 4)

    internal fun owns(player: Player, id: Int): Boolean =
        player.inventory.contains(id) || player.equipment.contains(id) || player.bank.contains(id)

    private fun pendant(player: Player, npc: Npc, id: Int) {
        if (!near(player, npc)) return
        if (owns(player, id)) {
            player.sendMessage("You already have a pendant.")
        } else if (player.inventory.add(id)) {
            Entrances.itemBox(player, id, "${npc.def().name} gives you a pendant.")
        } else {
            player.sendMessage("You need a free inventory space for the pendant.")
        }
    }

    internal fun inn(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue().npc(npc.id, when (stage) {
            Quest.NOT_STARTED -> "I seek a hero to go on an important mission!"
            Quest.COMPLETED_ARMADYL -> "Ha! You cannot kill me, human!"
            Quest.COMPLETED_LUCIEN -> "You served me well, hero."
            else -> "I told you not to meet me here again!"
        })
        if (stage == Quest.NOT_STARTED) {
            dialogue.options(HERO, { mission(it, npc) }, LUCIEN_PENDANT, { pendant(it, npc, Quest.LUCIEN_PENDANT) },
                "Lots of heroes about these days.", {
                    it.newDialogue().npc(npc.id, "If you see any, point them in my direction.").open()
                })
        } else {
            dialogue.options(LUCIEN_PENDANT, { pendant(it, npc, Quest.LUCIEN_PENDANT) }, "Remind me of the mission.", {
                it.newDialogue().npc(npc.id, "I need the Staff of Armadyl from the Temple of Ikov, near Hemenster.",
                    "You will find me at my house north of Varrock.").open()
            })
        }
        dialogue.open()
    }

    private fun mission(player: Player, npc: Npc) {
        player.newDialogue().player("I am a mighty hero!")
            .npc(npc.id, "I require the Staff of Armadyl from the Temple of Ikov, near Hemenster.",
                "Take care, hero. There is a dangerous monster in the temple.")
            .options("Why can't you get it yourself?", {
                it.newDialogue().npc(npc.id, "The Guardians have set up a magical barrier I cannot overcome.")
                    .options(ACCEPT, { hero -> acceptMission(hero, npc) }, "I'll pass this time.", {}).open()
            }, ACCEPT, { acceptMission(it, npc) }, "That sounds far too dangerous.", {
                it.newDialogue().npc(npc.id, "Wimp! Call yourself a hero?").open()
            }, "What's the reward?", {
                it.newDialogue().npc(npc.id, "I will reward you well if you bring me the staff.")
                    .options(ACCEPT, { hero -> acceptMission(hero, npc) }, "I'll pass this time.", {}).open()
            }).open()
    }

    private fun acceptMission(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, "The monster can only be killed with a weapon of ice.",
            "There are many other dangers. Take this pendant for the Chamber of Fear.")
            .npc(npc.id, "I will be at my house in the forest north of Varrock.")
            .then {
                if (!near(it, npc) || Quest.stage(it) != Quest.NOT_STARTED) return@then
                if (!owns(it, Quest.LUCIEN_PENDANT) && !it.inventory.hasSpaceFor(Item(Quest.LUCIEN_PENDANT))) {
                    it.sendMessage("You need a free inventory space for Lucien's pendant.")
                    return@then
                }
                if (Quest.advance(it, Quest.NOT_STARTED, Quest.STARTED) && !owns(it, Quest.LUCIEN_PENDANT)) {
                    pendant(it, npc, Quest.LUCIEN_PENDANT)
                }
            }.open()
    }

    internal fun house(player: Player, npc: Npc) {
        if (Quest.completed(player)) {
            player.sendMessage("You have completed the Temple of Ikov quest.")
            return
        }
        val dialogue = player.newDialogue().npc(npc.id, "Have you got the Staff of Armadyl yet?")
        if (Quest.stage(player) == Quest.WINELDA_PAID && player.inventory.contains(Quest.STAFF)) {
            dialogue.options(GIVE_STAFF, {
                it.newDialogue().player("Yes! Here it is.")
                    .npc(npc.id, "I can feel the power of the staff running through me!",
                        "I suppose you want your reward. I shall grant you much power!")
                    .then { recipient -> if (near(recipient, npc)) Quest.completeForLucien(recipient) }.open()
            }, "No, not yet.", {})
        } else {
            dialogue.player("No, not yet.")
        }
        dialogue.open()
    }

    internal fun winelda(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        if (stage == Quest.WARRIOR_DEFEATED) {
            dialogue.npc(npc.id, "Hehe! We see you're in a pickle!", "Wants to be getting over the nasty lava do we?")
                .options("Nah, not bothered!", {}, "Yes we do!", { explainCrossing(it, npc) },
                    ASK_CROSSING, { explainCrossing(it, npc) }).open()
            return
        }
        val paid = crossingPaid(player)
        dialogue.npc(npc.id, if (paid) "We helps those that helps poor Winelda!"
            else "Get Winelda twenty limpwurt roots for her pot, and we'll get you across.")
            .options(if (paid) CROSS_LAVA else PAY_ROOTS, { cross(it, npc) }, "Maybe later.", {})
            .open()
    }

    private fun explainCrossing(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, "I'm knowing some magic trickesses! I could get over easy as that!",
            "Get Winelda twenty limpwurt roots for her pot. Then we shows them some magic!")
            .then { if (near(it, npc)) Quest.advance(it, Quest.WARRIOR_DEFEATED, Quest.WINELDA_SPOKEN) }.open()
    }

    private fun cross(player: Player, npc: Npc) {
        if (!near(player, npc)) return
        if (!crossingPaid(player)) {
            val fee = Item(LIMPWURT_ROOTS, ROOT_FEE)
            if (!player.inventory.contains(fee) || !player.inventory.remove(fee)) {
                player.newDialogue().npc(npc.id, "We needs twenty limpwurt roots for the pot!").open()
                return
            }
            player.ikovCrossingPaid = true
        }
        player.overlays.closeAll()
        Entrances.travel(player, wineldaLanding, "Hold on tight!", delay = 3, animation = 714) {
            Quest.advance(it, Quest.WINELDA_SPOKEN, Quest.WINELDA_PAID)
        }
    }

    internal fun guardian(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue().npc(npc.id, when (stage) {
            Quest.HELPING_ARMADYL -> "Hurry, friend! Time is against us. Have you defeated Lucien?"
            Quest.COMPLETED_ARMADYL -> "Go in peace, friend."
            else -> "Thou hast reached the temple of our master, the god Armadyl."
        })
        if (stage == Quest.WINELDA_PAID) {
            dialogue.options(SEEK_STAFF, { askForStaff(it, npc) }, ARMADYL_PENDANT, {
                pendant(it, npc, Quest.ARMADYL_PENDANT)
            }, "What are your kind and what are you doing here?", {
                it.newDialogue().npc(npc.id, "We are the Guardians of Armadyl. We have kept the temple safe for ages.",
                    "The Mahjarrat seek what lies here, but the staff must never fall into their hands.").open()
            }, "Out of my way, fool!", {
                it.newDialogue().npc(npc.id, "I may be a fool, but I will not step aside.").open()
            })
        } else {
            dialogue.options(ARMADYL_PENDANT, { pendant(it, npc, Quest.ARMADYL_PENDANT) }, "Go in peace.", {})
        }
        dialogue.open()
    }

    private fun askForStaff(player: Player, npc: Npc) {
        if (!near(player, npc) || Quest.stage(player) != Quest.WINELDA_PAID) return
        if (player.equipment.contains(Quest.LUCIEN_PENDANT) || owns(player, Quest.STAFF)) {
            player.newDialogue().npc(npc.id, "Thou art an agent of Lucien!").then {
                if (near(it, npc)) npc.combat.attack(it)
            }.open()
            return
        }
        player.newDialogue().npc(npc.id, "We are the Guardians of the Staff. Why dost thou seek it?")
            .options(EXPLAIN_LUCIEN, {
                it.newDialogue().npc(npc.id, "Thou art working for that spawn of evil?",
                    "Fool! You must be cleansed to save your soul!")
                    .options("How dare you call me a fool!", { visitor -> driveOff(visitor, npc) },
                        "I just thought of something I must do!", { visitor -> driveOff(visitor, npc) },
                        BATH, { visitor -> askForHelp(visitor, npc) }).open()
            }, "Give it to me!", { it.newDialogue().npc(npc.id, "The staff is sacred!").open() },
                "I collect rare and powerful artefacts.", {
                    it.newDialogue().npc(npc.id, "Your worldly greed has darkened your soul!").open()
                }).open()
    }

    private fun askForHelp(player: Player, npc: Npc) {
        player.newDialogue().text("The Guardian splashes holy water over you.")
            .npc(npc.id, "You have been cleansed! Lucien must not get hold of the staff.",
                "If you know where he is, you can help us defeat him.")
            .options(HELP, {
                it.newDialogue().npc(npc.id, "If you defeat him, he will be banished from this plane for a while.",
                    "You will need this pendant to attack him.").then { pilgrim ->
                    if (!near(pilgrim, npc) || pilgrim.equipment.contains(Quest.LUCIEN_PENDANT) ||
                        owns(pilgrim, Quest.STAFF) || Quest.stage(pilgrim) != Quest.WINELDA_PAID) return@then
                    if (!owns(pilgrim, Quest.ARMADYL_PENDANT) &&
                        !pilgrim.inventory.hasSpaceFor(Item(Quest.ARMADYL_PENDANT))) {
                        pilgrim.sendMessage("You need a free inventory space for the Armadyl pendant.")
                    } else if (Quest.advance(pilgrim, Quest.WINELDA_PAID, Quest.HELPING_ARMADYL) &&
                        !owns(pilgrim, Quest.ARMADYL_PENDANT)) {
                        pendant(pilgrim, npc, Quest.ARMADYL_PENDANT)
                    }
                }.open()
            }, "No! I shall not turn against my employer!", { driveOff(it, npc) }, "I need time to think.", {})
            .open()
    }

    private fun driveOff(player: Player, npc: Npc) {
        if (near(player, npc)) npc.combat.attack(player)
    }
}
