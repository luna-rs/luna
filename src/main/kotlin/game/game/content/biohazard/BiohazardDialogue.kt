
package game.content.biohazard

import game.content.biohazard.Biohazard as Quest
import game.content.biohazard.Biohazard.admittedAsDoctor
import game.content.biohazard.Biohazard.admittedAsPriest
import game.content.plagueCity.PlagueCity
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import game.content.undergroundPass.UndergroundPassQuest
import io.luna.game.model.mob.Player

/**
 * The native conversations from Elena's request through King Lathas's confession.
 *
 * @author lare96
 */
object BiohazardDialogue {
    const val ACCEPT = "I'll try to retrieve it for you."
    const val CROSS = "Right, let's cross the wall."
    const val REPLACE = "I've lost some of the things you gave me."
    const val FRIEND = "I'm a friend of Elena's."
    const val GUIDOR = "I need touch paper for Guidor."
    const val HELP = "Elena sent me to ask for your help."
    const val EXPLAIN = "I don't understand."
    const val HOLD_BREATH = "Hold your breath and count to ten."
    private const val DISCLOSE = "I'm carrying a plague sample."
    private const val LEAVE = "I'll be back later."

    fun elena(player: Player, npc: Npc) {
        val portrait = PlagueCity.ELENA_HOME_PORTRAIT
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            0 -> {
                if (!Quest.rescuedElena(player)) {
                    chat.npc(portrait, "You should speak to my father, Edmond, about West Ardougne.")
                } else {
                    chat.npc(portrait, "Thank you for rescuing me. The mourners took my distillator. I can't test the samples without it.")
                        .options(ACCEPT, {
                            if (near(it, npc) && Quest.rescuedElena(it) && Quest.advance(it, 0, Quest.STARTED)) {
                                it.newDialogue().npc(portrait, "They found the tunnel. Speak to Jerico by the chapel. He knows another way across.").open()
                            }
                        }, "Good luck finding it.", {})
                }
            }
            Quest.STARTED -> chat.npc(portrait, "Talk to Jerico by the chapel about getting across the wall.")
            Quest.SPOKE_TO_JERICO, Quest.FED_TOWER -> chat.npc(portrait, "Distract the watchtower guards so Omart can help you across.")
            Quest.RELEASED_PIGEONS -> chat.npc(portrait, "The guards are watching the birds. This is your chance to cross.")
            Quest.CROSSED_WALL, Quest.SPOILED_STEW -> chat.npc(portrait, "I still need the distillator from the mourners' headquarters.")
            Quest.FOUND_DISTILLATOR -> {
                if (!player.inventory.contains(Quest.DISTILLATOR)) {
                    chat.npc(portrait, "If you've lost it, go back and search the mourners' crate again.")
                } else {
                    chat.npc(portrait, "That's my distillator! Let's see what the samples tell us.")
                        .npc(portrait, "The touch paper hasn't changed colour. Take these three vials and the plague sample to Guidor in Varrock.")
                        .npc(portrait, "Ask the chemist in Rimmington for more touch paper. Be careful with the sample. It won't survive teleporting.")
                        .then { if (near(it, npc)) Quest.handOverDistillator(it) }
                }
            }
            Quest.DELIVERED_DISTILLATOR, Quest.SPOKE_TO_CHEMIST -> chat.npc(portrait, "What brings you back?")
                .options(REPLACE, {
                    if (near(it, npc)) Quest.replaceSamples(it)
                }, "What do I need to do?", {
                    it.newDialogue().npc(portrait, "Ask the chemist for touch paper. His errand boys can smuggle the vials into Varrock. Then see Guidor.").open()
                })
            Quest.FOUND_SECRET -> chat.npc(portrait, "What did Guidor find?")
                .player("There is no plague. Someone has been lying to us.")
                .npc(portrait, "Then this is bigger than either of us. You need to speak to the King of East Ardougne.")
                .then { if (near(it, npc)) Quest.advance(it, Quest.FOUND_SECRET, Quest.TOLD_ELENA) }
            Quest.TOLD_ELENA -> chat.npc(portrait, "Go to the castle and speak to King Lathas.")
            else -> chat.npc(portrait, "Let me know when you hear from King Lathas again.")
        }
        chat.open()
    }

    fun jerico(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.STARTED -> chat.npc(npc.id, "Elena told me you'd come. My pigeons carry messages across the wall.")
                .npc(npc.id, "Omart and Kilron have a rope ladder. Meet Omart by the south end of the wall.")
                .then { if (near(it, npc)) Quest.advance(it, Quest.STARTED, Quest.SPOKE_TO_JERICO) }
            Quest.SPOKE_TO_JERICO -> chat.npc(npc.id, "My pigeons are behind the house. They might distract the mourners at the watchtower.")
            Quest.FED_TOWER -> chat.npc(npc.id, "Try releasing my pigeons beside the bird feed.")
            Quest.RELEASED_PIGEONS -> chat.npc(npc.id, "The birds have distracted the guards. Go and find Omart.")
            else -> chat.npc(npc.id, "Can I help you?")
        }
        chat.open()
    }

    fun wall(player: Player, npc: Npc) {
        val omart = npc.id == Quest.OMART
        val allowed = if (omart) Quest.RELEASED_PIGEONS..Quest.FOUND_DISTILLATOR
                      else Quest.CROSSED_WALL..Quest.COMPLETE
        if (Quest.stage(player) !in allowed) {
            player.newDialogue().npc(npc.id, if (omart && Quest.stage(player) in Quest.SPOKE_TO_JERICO..Quest.FED_TOWER)
                "The tower guards would spot us. Can you distract them? Try asking Jerico."
                else "I can't risk putting the ladder up now.").open()
            return
        }
        player.newDialogue().npc(npc.id, if (omart) "The guards are distracted. Kilron is ready with the other end of the ladder."
            else "Do you want to go back across the wall?")
            .options(CROSS, {
                if (near(it, npc) && Quest.stage(it) in allowed) BiohazardScenes.climbWall(it, omart)
            }, LEAVE, {}).open()
    }

    /**
     * Handles quest business from the Chemist's normal talk entry point.
     */
    fun chemist(player: Player, lamps: (Player) -> Unit): Boolean {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.DELIVERED_DISTILLATOR -> {
                chat.npc(Quest.CHEMIST, "I'm just closing. Can you come back another time?")
                if (player.inventory.contains(Quest.SAMPLE)) {
                    chat.options(DISCLOSE, ::confiscate, FRIEND, {
                        it.newDialogue().npc(Quest.CHEMIST, "Elena? How are things in Ardougne? I heard there's been a plague scare.")
                            .options(DISCLOSE, ::confiscate, GUIDOR, ::touchPaper, LEAVE, {}).open()
                    }, "I'd like to ask about lamps.", lamps, LEAVE, {})
                } else {
                    chat.options("I'd like to ask about lamps.", lamps, LEAVE, {})
                }
            }
            Quest.SPOKE_TO_CHEMIST -> {
                chat.npc(Quest.CHEMIST, "Do you need more touch paper?")
                    .options("Yes, please.", {
                        if (Quest.stage(it) == Quest.SPOKE_TO_CHEMIST && Quest.give(it, Quest.TOUCH_PAPER)) {
                            it.sendMessage("The chemist gives you some touch paper.")
                        }
                    }, "I'd like to ask about lamps.", lamps, "No, thanks.", {})
            }
            else -> return false
        }
        chat.open()
        return true
    }

    private fun confiscate(player: Player) {
        if (Quest.stage(player) == Quest.DELIVERED_DISTILLATOR && player.inventory.remove(Item(Quest.SAMPLE))) {
            player.newDialogue().npc(Quest.CHEMIST, "That sample belongs in a lab! I'm taking it off you.").open()
        }
    }

    private fun touchPaper(player: Player) {
        player.newDialogue().npc(Quest.CHEMIST, "For Guidor? Then you can have some. But the Varrock guards are searching for suspicious vials.")
            .npc(Quest.CHEMIST, "Give a vial each to the painter, the gambler and the drunk outside. Have them meet you at the Dancing Donkey Inn.")
            .then {
                if (Quest.stage(it) == Quest.DELIVERED_DISTILLATOR && it.inventory.contains(Quest.SAMPLE) &&
                    (Quest.owns(it, Quest.TOUCH_PAPER) || Quest.give(it, Quest.TOUCH_PAPER))) {
                    Quest.advance(it, Quest.DELIVERED_DISTILLATOR, Quest.SPOKE_TO_CHEMIST)
                }
            }.open()
    }

    fun send(player: Player, npc: Npc, errand: BiohazardErrand) {
        val chat = player.newDialogue()
        if (Quest.stage(player) != Quest.SPOKE_TO_CHEMIST) {
            chat.npc(npc.id, "I'm busy at the moment.").open()
        } else if (errand.carrying(player)) {
            chat.npc(npc.id, "I'll see you at the Dancing Donkey Inn.").open()
        } else {
            val options = Quest.vials.keys.map(::vialOption)
            chat.player("Could you take a vial to Varrock for me?")
                .npc(npc.id, "I can meet you at the Dancing Donkey Inn.")
                .options(options[0], { sendVial(it, npc, errand, Quest.ETHENEA) },
                    options[1], { sendVial(it, npc, errand, Quest.HONEY) },
                    options[2], { sendVial(it, npc, errand, Quest.BROLINE) }, LEAVE, {}).open()
        }
    }

    fun vialOption(id: Int) = "Give the vial of ${Quest.vials.getValue(id)}."

    private fun sendVial(player: Player, npc: Npc, errand: BiohazardErrand, id: Int) {
        if (near(player, npc) && errand.send(player, id)) {
            player.newDialogue().npc(npc.id, "Right, I'll see you in Varrock.").open()
        } else player.sendMessage("You haven't got that vial to give.")
    }

    fun receive(player: Player, npc: Npc, errand: BiohazardErrand) {
        val chat = player.newDialogue()
        if (Quest.stage(player) == Quest.SPOKE_TO_CHEMIST && errand.carrying(player)) {
            val correct = errand.hasCorrectVial(player)
            chat.player("How was your journey?")
                .npc(npc.id, if (correct) "Here's your vial, safe and sound." else errand.lostVial)
                .then { if (near(it, npc)) errand.collect(it) }
        } else chat.npc(npc.id, "Hello, traveller.")
        chat.open()
    }

    fun nurse(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, if (Quest.stage(player) == Quest.SPOILED_STEW)
            "The mourners have food poisoning? There's a spare gown in my cupboard."
            else "I help the sick here in West Ardougne.").open()
    }

    fun mourner(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        if (Quest.stage(player) == Quest.SPOILED_STEW && player.admittedAsDoctor && Quest.wearingDoctorGown(player)) {
            chat.npc(npc.id, "Thank goodness you're here, doctor. That stew has made me terribly ill. What should I do?")
                .options(HOLD_BREATH, { expose(it, npc) }, "I can pray for you.", { expose(it, npc) },
                    "I'm afraid it's fatal.", { expose(it, npc) }).open()
        } else chat.npc(npc.id, "I don't feel like talking.").open()
    }

    private fun expose(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, "What sort of advice is that? You're no doctor!")
            .then {
                if (near(it, npc) && Quest.stage(it) == Quest.SPOILED_STEW && it.admittedAsDoctor &&
                    Quest.wearingDoctorGown(it)) npc.combat.attack(it)
            }.open()
    }

    fun wife(player: Player, npc: Npc) {
        player.newDialogue().npc(npc.id, when {
            Quest.stage(player) != Quest.SPOKE_TO_CHEMIST -> "I'm sorry, I must look after my husband. He's very ill."
            Quest.wearingPriestRobes(player) -> "Father, thank heavens you're here! Please go in and see Guidor."
            else -> "My husband is very ill. I only want him to see a priest."
        }).open()
    }

    fun guidor(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        when {
            Quest.stage(player) >= Quest.FOUND_SECRET -> chat.npc(npc.id, "I still can't understand why they would lie about the plague.")
            Quest.stage(player) != Quest.SPOKE_TO_CHEMIST -> chat.npc(npc.id, "I'm afraid I'm too unwell for visitors.")
            !player.admittedAsPriest -> chat.npc(npc.id, "Please speak to my wife before coming to see me.")
            else -> chat.npc(npc.id, "My wife isn't usually one to let visitors in. What brings you here?")
                .options(HELP, {
                    if (!near(it, npc) || Quest.stage(it) != Quest.SPOKE_TO_CHEMIST) return@options
                    if (Quest.testSample(it)) {
                        it.newDialogue().npc(npc.id, "The touch paper hasn't changed. Whatever is in the sample, there is no plague.")
                            .npc(npc.id, "Someone has been lying to you. The question is why.").open()
                    } else it.newDialogue().npc(npc.id, "I need the sample, all three vials and touch paper before I can run the test.").open()
                }, "I should go.", {})
        }
        chat.open()
    }

    fun lathas(player: Player, npc: Npc) {
        if (Quest.stage(player) == Quest.COMPLETE) {
            UndergroundPassQuest.lathas(player, npc)
            return
        }
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.TOLD_ELENA -> chat.player("Guidor has proved that the plague is a hoax.")
                .npc(npc.id, "You're right. I told that lie to protect my people from something far worse.")
                .options(EXPLAIN, {
                    it.newDialogue().npc(npc.id, "King Tyras sailed west. The Dark Lord captured him and made him drink from the Chalice of Eternity.")
                        .npc(npc.id, "It corrupted him. The wall protects my people while I wait for my scouts to find a way through the mountains.")
                        .player("How do you know so much about Tyras?")
                        .npc(npc.id, "He is my brother. I'll need your help when my scouts return.")
                        .then { visitor -> if (near(visitor, npc)) Quest.finish(visitor) }.open()
                }, LEAVE, {})
            else -> chat.npc(npc.id, "The king is attending to other matters.")
        }
        chat.open()
    }

    private fun near(player: Player, npc: Npc) = player.isAlive && npc.state == EntityState.ACTIVE &&
        player.position.isWithinDistance(npc.position, 4)
}
