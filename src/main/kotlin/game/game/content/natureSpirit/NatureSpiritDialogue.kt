package game.content.natureSpirit

import api.predef.ext.*
import game.content.mortMyre.MortMyre
import game.content.natureSpirit.NatureSpirit as Quest
import game.content.priestInPeril.PriestInPeril
import game.obj.entrances.Entrances
import game.player.Animations
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic

/**
 * Drezel's request, Filliman's ritual and the conversations that advance the story.
 *
 * @author lare96
 */
object NatureSpiritDialogue {
    const val OTHER_QUEST = "Is there anything else interesting to do around here?"
    const val OFFER_HELP = "Well, what is it? I may be able to help."
    const val LOOK_FOR_FILLIMAN = "Yes, I'll go and look for him."
    const val ACCEPT = "Yes, I'm sure."
    const val GHOSTSPEAK = "I'm wearing an amulet of ghost speak!"
    const val HELP_FILLIMAN = "How can I help?"
    const val ANOTHER_SCROLL = "Could I have another bloom scroll please?"
    const val SOLVED_PUZZLE = "I think I've solved the puzzle!"
    const val BLESS_ME = "Filliman gave me a druidic spell. Can you bless me so I can cast it?"
    const val PICKED_FUNGUS = "I picked a fungus growing on a log."
    const val SHOW_MIRROR = "Look in the mirror. See how the swamp shows through you?"

    fun drezel(player: Player, npc: Npc): Boolean {
        val stage = Quest.stage(player)
        if (PriestInPeril.stage(player) < PriestInPeril.WARNED ||
            !PriestInPeril.owns(player, PriestInPeril.WOLFBANE)) return false
        if (stage == Quest.UNSTARTED && !Quest.canStart(player)) {
            player.newDialogue().npc(Quest.DREZEL, "Father Aereck in Lumbridge could use your help with a restless ghost. Come back after you've helped him.").open()
            return true
        }
        when (stage) {
            Quest.UNSTARTED -> start(player)
            Quest.RECEIVED_SCROLL -> player.newDialogue()
                .player(BLESS_ME)
                .npc(Quest.DREZEL, "Very well. May Saradomin bless you.")
                .then {
                    if (Quest.advance(it, Quest.RECEIVED_SCROLL, Quest.BLESSED)) {
                        it.animation(Animations.PRAY)
                        npc.speak("Ashustru, blessidium, adverturasi, fidum!")
                        NatureSpiritScene.magic(it, npc, emptyList())
                        it.graphic(Graphic(259, 0, 30))
                    }
                }.open()
            else -> player.newDialogue().npc(Quest.DREZEL, when (stage) {
                Quest.STARTED, Quest.ENTERED_SWAMP -> "Look for Filliman in the south of Mort Myre. Keep clear of the ghasts."
                Quest.FAILED_TALK -> "Father Urhney might know how to speak with a ghost."
                Quest.SPOKEN -> "Find something that shows Filliman what he has become."
                Quest.REFLECTION -> "Filliman was always leaving things around his camp. Take a good look."
                Quest.RETURNED_JOURNAL -> "Have you offered to help him work out what to do next?"
                Quest.BLESSED -> "You are blessed. Try the spell Filliman gave you."
                Quest.COMPLETE -> "I'm glad my old friend can look after the swamp again."
                else -> "Speak to Filliman again when you've done what he asked."
            }).open()
        }
        return true
    }

    private fun start(player: Player) {
        player.newDialogue().npc(Quest.DREZEL, "How are your travels in Morytania?")
            .options(OTHER_QUEST, { adventurer ->
                adventurer.newDialogue().npc(Quest.DREZEL, "There is something you could do for me, though it is dangerous.")
                    .options(OFFER_HELP, { helper ->
                        helper.newDialogue()
                            .npc(Quest.DREZEL, "I haven't heard from my friend Filliman Tarlock. He's a druid who lives in the south of Mort Myre.",
                                "The swamp is infested with ghasts. They rot any food they touch. Will you go and look for him?")
                            .options(LOOK_FOR_FILLIMAN, { volunteer ->
                                volunteer.newDialogue().npc(Quest.DREZEL, "Are you sure? If you lose your way, make for the temple.")
                                    .options(ACCEPT, Quest::start, "Sorry, I can't help.", {}).open()
                            }, "Sorry, I can't help.", {}).open()
                    }, "Sorry, I'm busy.", {}).open()
            }, "I'm going to look around.", {}).open()
    }

    fun filliman(player: Player, npc: Npc) {
        if (!NatureSpiritScene.owns(player, npc)) return
        val current = Quest.stage(player)
        if (current == Quest.COMPLETE) {
            player.newDialogue().npc(Quest.SPIRIT, "Welcome to the Altar of Nature. Keep those ghasts at bay, my friend!").open()
            return
        }
        if (!Quest.ghostSpeak(player)) {
            Quest.advance(player, Quest.ENTERED_SWAMP, Quest.FAILED_TALK)
            player.newDialogue().npc(npc.id, "Ahhrrs... ooooh...").player("I can't make any sense of that.").open()
            return
        }
        val dialogue = player.newDialogue()
        when (current) {
            Quest.ENTERED_SWAMP, Quest.FAILED_TALK -> dialogue.npc(Quest.FILLIMAN, "You can hear me? At last, someone who can understand!")
                .options(GHOSTSPEAK, {
                    if (Quest.advance(it, current, Quest.SPOKEN)) {
                        it.newDialogue().npc(Quest.FILLIMAN, "Ghost? Don't be ridiculous. I feel perfectly alive.").open()
                    }
                }, "I'll be back later.", {})
            Quest.SPOKEN -> dialogue.npc(Quest.FILLIMAN, "You keep saying I'm a ghost. How could I still see everything if I were dead?")
            Quest.REFLECTION -> dialogue.npc(Quest.FILLIMAN, "There must be a reason I'm still here. I need my journal. I remember something about a knot.")
            Quest.RETURNED_JOURNAL -> dialogue.npc(Quest.FILLIMAN, "My journal describes how I could become a nature spirit.")
                .options(HELP_FILLIMAN, ::explainRitual, "I'll be back later.", {})
            in Quest.RECEIVED_SCROLL..Quest.CAST_SCROLL -> dialogue.npc(Quest.FILLIMAN, when (current) {
                Quest.RECEIVED_SCROLL -> "You need a priest's blessing before you cast the spell. Try Drezel."
                Quest.BLESSED -> "The spell should make something bloom if you cast it beside a rotting log."
                else -> "Harvest the fungus from a log where you've cast the spell."
            }).options(ANOTHER_SCROLL, Quest::giveScroll, "I'll be back later.", {})
            Quest.PICKED_FUNGUS -> dialogue.npc(Quest.FILLIMAN, "Did the spell bring anything to life?")
                .player(PICKED_FUNGUS)
                .npc(Quest.FILLIMAN, "The fungus is something from nature. We still need something with faith and something I gave freely.")
                .then { Quest.advance(it, Quest.PICKED_FUNGUS, Quest.IDENTIFIED_FUNGUS) }
            Quest.IDENTIFIED_FUNGUS -> dialogue.npc(Quest.FILLIMAN, "The journal says to arrange the offerings on the three stones. Something with faith stands south of me.")
                .options(SOLVED_PUZZLE, { ritual(it, npc) }, ANOTHER_SCROLL, Quest::giveScroll, "I'll be back later.", {})
            Quest.RITUAL -> dialogue.npc(Quest.FILLIMAN, "Come into the grotto, where I can finish the transformation.")
            Quest.ENTERED_GROTTO -> dialogue.npc(Quest.FILLIMAN, "Thank you, my friend. Stand back while I complete the transformation.")
                .then { transform(it, npc) }
            Quest.TRANSFORMED -> {
                if (MortMyre.SILVER_SICKLE in player.inventory) {
                    dialogue.npc(Quest.SPIRIT, "I'll bless your silver sickle. Use it to make the swamp bloom, then fill a pouch with the harvest.",
                        "The filled pouch will reveal ghasts. Release three of their spirits and report back to me.")
                        .then(Quest::blessSickle)
                } else dialogue.npc(Quest.SPIRIT, "Bring me a silver sickle. It can be made from a silver bar and a sickle mould.")
            }
            in Quest.BLESSED_SICKLE until Quest.THIRD_GHAST -> dialogue.npc(Quest.SPIRIT,
                "Defeat three ghasts in the swamp. You can bless another sickle in the grotto waters if you lose yours.",
                "Once your pouch is empty, fill it again with three things that bloomed.")
            Quest.THIRD_GHAST -> dialogue.npc(Quest.SPIRIT, "You have released three troubled spirits. Now I can dedicate this grotto to nature.")
                .then {
                    if (NatureSpiritScene.owns(it, npc) && Quest.ghostSpeak(it) && Quest.stage(it) == Quest.THIRD_GHAST) {
                        NatureSpiritScene.magic(it, npc, listOf(npc.position.translate(-1, 1), npc.position.translate(1, 1)))
                        Quest.finish(it)
                    }
                }
            else -> return
        }
        dialogue.open()
    }

    fun showMirror(player: Player, npc: Npc, slot: Int) {
        if (!NatureSpiritScene.owns(player, npc) || !Quest.ghostSpeak(player) ||
            Quest.stage(player) != Quest.SPOKEN || player.inventory[slot]?.id != Quest.MIRROR) return
        player.newDialogue().player(SHOW_MIRROR)
            .npc(Quest.FILLIMAN, "The mirror shows the swamp perfectly, but I see nothing of myself.",
                "I think you might be right. I need to find my journal and work out what to do.")
            .then { Quest.advance(it, Quest.SPOKEN, Quest.REFLECTION) }.open()
    }

    fun returnJournal(player: Player, npc: Npc, slot: Int) {
        if (!NatureSpiritScene.owns(player, npc) || !Quest.ghostSpeak(player) ||
            Quest.stage(player) != Quest.REFLECTION || player.inventory[slot]?.id != Quest.JOURNAL) return
        player.newDialogue().npc(Quest.FILLIMAN, "My journal! It's all coming back to me. I came to a bitter end, but I can do something about what comes next.")
            .then {
                if (it.inventory[slot]?.id == Quest.JOURNAL && Quest.advance(it, Quest.REFLECTION, Quest.RETURNED_JOURNAL)) {
                    it.inventory[slot] = null
                }
            }.open()
    }

    private fun explainRitual(player: Player) {
        player.newDialogue().npc(Quest.FILLIMAN, "The ritual needs something from nature, something with faith, and something freely given by the spirit-to-be.",
            "I can help with the first. Ask a priest to bless you, then cast this spell beside a rotting log.")
            .then(Quest::giveScroll).open()
    }

    private fun ritual(player: Player, npc: Npc) {
        if (!NatureSpiritScene.owns(player, npc) || Quest.stage(player) != Quest.IDENTIFIED_FUNGUS) return
        if (player.position != Quest.faithStone || Quest.offerings(player) and Quest.OFFERINGS != Quest.OFFERINGS) {
            player.newDialogue().npc(Quest.FILLIMAN, "Something is still missing. Check the offerings and where you're standing.").open()
            return
        }
        NatureSpiritScene.magic(player, npc, listOf(Quest.faithStone, Quest.natureStone, Quest.spiritStone))
        if (Quest.advance(player, Quest.IDENTIFIED_FUNGUS, Quest.RITUAL)) {
            player.newDialogue().npc(Quest.FILLIMAN, "It worked! Come into the grotto for the final part of my transformation.").open()
        }
    }

    private fun transform(player: Player, npc: Npc) {
        if (!NatureSpiritScene.owns(player, npc) || Quest.stage(player) != Quest.ENTERED_GROTTO) return
        val tile = npc.position
        NatureSpiritScene.magic(player, npc, listOf(tile.translate(-2, 1), tile.translate(2, 1), tile.translate(0, -2)))
        Entrances.sequence(player, null, null, {
            if (Quest.advance(player, Quest.ENTERED_GROTTO, Quest.TRANSFORMED)) {
                NatureSpiritScene.update(player)
                player.newDialogue().npc(Quest.SPIRIT, "The transformation is complete. Bring a silver sickle and I'll show you how to face the ghasts.").open()
            }
        })
    }
}