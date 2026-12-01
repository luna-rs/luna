package game.content.shiloVillage

import game.content.junglePotion.JunglePotion
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import game.content.shiloVillage.ShiloVillage as Quest

/**
 * Mosol Rei's request and Trufitus's investigation dialogue.
 *
 * @author lare96
 */
object ShiloDialogue {
    val mosolPosition = Position(2883, 2951)
    val trufitusPosition = Position(2809, 3086)
    const val WHY_RUN = "Why do I need to run?"
    const val WHO_IS_SHE = "Rashiliyia? Who is she?"
    const val WHAT_CAN_WE_DO = "What can we do?"
    const val SEE_SHAMAN = "I'll go to see the Shaman."
    const val TAKE_BELT = "Yes, I'm sure and I'll take the Wampum belt to Trufitus."
    const val LEGEND = "Mosol Rei said something about a legend?"
    const val LOOK_FOR_TEMPLE = "I am going to search for Ah Za Rhoon!"
    const val ACCEPT = "Yes, I will seriously look for Ah Za Rhoon and I'd appreciate your help."
    const val SACRED_GROUND = "Is there any sacred ground around here?"

    private const val GOODBYE = "Okay, thanks for your help."

    fun mosol(player: Player) {
        when {
            Quest.complete(player) -> player.newDialogue().npc(Quest.MOSOL,
                "We have removed the threat of Rashiliyia. Thank you for helping our village, Bwana.")
                .open()
            !Quest.canStart(player) -> player.newDialogue().npc(Quest.MOSOL,
                "Go and talk to Trufitus at Tai Bwo Wannai, Bwana. I believe he needs your help.").open()
            Quest.stage(player) > Quest.NOT_STARTED || Quest.owns(player, Quest.BELT) ->
                player.newDialogue().npc(Quest.MOSOL, "I hope Trufitus can tell you how to stop Rashiliyia.").open()
            else -> player.newDialogue().npc(Quest.MOSOL, "Run for your life! I'll hold them back as long as I can.")
                .options(WHY_RUN, ::whyRun, "Who are you?", ::introduceMosol, GOODBYE, ::goodbyeMosol).open()
        }
    }

    private fun introduceMosol(player: Player) {
        player.newDialogue().npc(Quest.MOSOL, "I am Mosol Rei, a warrior from this village. It is very dangerous here.")
            .options(WHY_RUN, ::whyRun, GOODBYE, ::goodbyeMosol).open()
    }

    private fun whyRun(player: Player) {
        player.newDialogue().player(WHY_RUN).npc(Quest.MOSOL, "Rashiliyia has returned and we are all doomed.")
            .options(WHO_IS_SHE, ::whoIsShe, GOODBYE, ::goodbyeMosol).open()
    }

    private fun whoIsShe(player: Player) {
        player.newDialogue().player(WHO_IS_SHE)
            .npc(Quest.MOSOL, "She is the Queen of the Dead. The undead she brought with her have overrun the village.")
            .options(WHAT_CAN_WE_DO, ::whatCanWeDo, GOODBYE, ::goodbyeMosol).open()
    }

    private fun whatCanWeDo(player: Player) {
        player.newDialogue().player(WHAT_CAN_WE_DO)
            .npc(Quest.MOSOL, "We are keeping the undead at bay. The shaman in Tai Bwo Wannai may know the legend.",
                "I have to stay here and defend our village.")
            .options(SEE_SHAMAN, ::offerBelt, GOODBYE, ::goodbyeMosol).open()
    }

    private fun offerBelt(player: Player) {
        player.newDialogue().player(SEE_SHAMAN)
            .npc(Quest.MOSOL, "If you are sure, take a Wampum belt to Trufitus. It tells him what happened here.")
            .options(TAKE_BELT, ::takeBelt, "I'm having second thoughts.", ::goodbyeMosol).open()
    }

    private fun takeBelt(player: Player) {
        if (Quest.stage(player) == Quest.NOT_STARTED && Quest.canStart(player)) {
            Quest.find(player, Quest.BELT, "Mosol gives you a Wampum belt for Trufitus.")
        }
    }

    private fun goodbyeMosol(player: Player) {
        player.newDialogue().npc(Quest.MOSOL, "Good luck, Bwana.").open()
    }

    /**
     * Gives Jungle Potion's conversation precedence until its original prerequisite is met.
     */
    fun trufitus(player: Player): Boolean {
        if (!Quest.canStart(player)) return false
        when (Quest.stage(player)) {
            Quest.NOT_STARTED -> {
                if (!player.inventory.contains(Quest.BELT)) return false
                show(player, Quest.BELT)
            }
            Quest.STARTED, Quest.FOUND_MOUND -> player.newDialogue()
                .npc(JunglePotion.TRUFITUS, "How goes your search for Ah Za Rhoon, Bwana?")
                .options("I don't know where to look.", {
                    it.newDialogue().npc(JunglePotion.TRUFITUS, "The name means magnificence floating on water.",
                        "Look by the water east of here.").then { p -> Quest.advance(p, Quest.FOUND_MOUND) }.open()
                }, GOODBYE, { it.overlays.closeWindows() }).open()
            Quest.COMPLETE -> player.newDialogue()
                .npc(JunglePotion.TRUFITUS, "The undead plague has lifted. You have done a great service, Bwana.")
                .then { Quest.advance(it, Quest.TRUFITUS_FIRST_FOLLOW_UP) }.open()
            Quest.TRUFITUS_FIRST_FOLLOW_UP -> player.newDialogue()
                .npc(JunglePotion.TRUFITUS, "Rashiliyia and her son can finally rest.")
                .then { Quest.advance(it, Quest.TRUFITUS_LAST_FOLLOW_UP) }.open()
            Quest.TRUFITUS_LAST_FOLLOW_UP -> return false
            else -> player.newDialogue().npc(JunglePotion.TRUFITUS,
                "If you show me what you have found, I may be able to help you, Bwana.").open()
        }
        return true
    }

    private fun explainLegend(player: Player) {
        player.newDialogue().npc(JunglePotion.TRUFITUS,
            "Rashiliyia was a powerful sorceress. The temple of Ah Za Rhoon may hold clues about her.",
            "The temple has long since crumbled. My research places it near the water.")
            .options(LOOK_FOR_TEMPLE, ::offerSearch, GOODBYE, { it.overlays.closeWindows() }).open()
    }

    private fun offerSearch(player: Player) {
        player.newDialogue().player(LOOK_FOR_TEMPLE)
            .npc(JunglePotion.TRUFITUS, "It could be buried deep beneath the jungle. Are you sure, Bwana?")
            .options(ACCEPT, {
                if (Quest.canStart(it) && Quest.stage(it) == Quest.NOT_STARTED &&
                    it.inventory.remove(Item(Quest.BELT))) {
                    Quest.advance(it, Quest.STARTED)
                    it.newDialogue().npc(JunglePotion.TRUFITUS,
                        "I will keep the belt here. Take some adventuring supplies before you set out.").open()
                }
            }, "I'm having second thoughts.", { it.overlays.closeWindows() }).open()
    }

    val evidence = setOf(Quest.BELT, Quest.PLAQUE, Quest.ZADIMUS_REMAINS, Quest.TATTERED, Quest.CRUMPLED, Quest.SHARD,
        Quest.NOTES, Quest.POMMEL, Quest.IVORY, Quest.CRYSTAL, Quest.BEADS, Quest.KEY, Quest.REMAINS)

    fun show(player: Player, id: Int) {
        if (!Quest.canStart(player) || !player.inventory.contains(id)) return
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        if (id == Quest.BELT && stage == Quest.NOT_STARTED) {
            dialogue.give(Item(id), "Trufitus studies the Wampum belt.", false)
                .npc(JunglePotion.TRUFITUS, "This message from Mosol Rei bears bad news, Bwana.")
                .options(LEGEND, ::explainLegend, "What do you know about Rashiliyia?", ::explainLegend).open()
            return
        }
        if (stage < Quest.STARTED) return
        val lines = when (id) {
            Quest.PLAQUE -> arrayOf("This is from Ah Za Rhoon. It reads: Here lies the traitor Zadimus.",
                "Let his spirit be forever tormented.")
            Quest.TATTERED -> arrayOf("This is ancient, Bwana. Perhaps you can still find Bervirius' tomb?")
            Quest.CRUMPLED -> arrayOf("Rashiliyia spared people wearing a bronze necklace. A ward may protect you.")
            Quest.POMMEL, Quest.IVORY -> arrayOf("You may be able to make a ward from that ivory and some bronze wire.")
            Quest.NOTES, Quest.CRYSTAL -> arrayOf("The tomb lies north of Ah Za Rhoon. Activate the crystal nearby.",
                "Its light will change as you approach the entrance.")
            Quest.BEADS -> arrayOf("This ward should protect you from Rashiliyia in her tomb.")
            Quest.SHARD, Quest.KEY -> arrayOf("Remember what Zadimus told you. A lock made of bone may fit that key.")
            Quest.REMAINS -> arrayOf("Try laying her remains to rest with her son, Bervirius.")
            Quest.BELT -> arrayOf("You have already told me about Rashiliyia, Bwana.")
            Quest.ZADIMUS_REMAINS -> {
                dialogue.npc(JunglePotion.TRUFITUS, "I sense a spirit in torment. You should bury the remains.")
                    .options(SACRED_GROUND, {
                        it.newDialogue().npc(JunglePotion.TRUFITUS, "The ground in the centre of this village is sacred.").open()
                    }, GOODBYE, { it.overlays.closeWindows() }).open()
                return
            }
            else -> return
        }
        dialogue.npc(JunglePotion.TRUFITUS, *lines)
        if (id == Quest.PLAQUE && !Quest.complete(player)) dialogue.then { Quest.record(it, Quest.Clue.PLAQUE) }
        dialogue.open()
    }
}
