package game.npc.spawn.rellekka

import api.predef.*
import game.content.fremennikTrials.DraugenHunt
import game.content.fremennikTrials.FremennikTrials
import game.content.fremennikTrials.MerchantTrial
import game.content.fremennikTrials.PeerPuzzle
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/*
 * Sigli the Huntsman and Peer the Seer make armour when talked to. Skulgrimen offers it from his own dialogue.
 */
npc1(FremennikArmour.SPINED.npc) {
    if (FremennikTrials.active(plr)) {
        plr.newDialogue().npc(targetNpc.id, "What do you have in mind?")
            .options(MerchantTrial.menu(plr, targetNpc.id, DialogueOption(DraugenHunt.OFFER, DraugenHunt::offer),
                DialogueOption("Ask about spined armour") { FremennikArmour.openMenu(it, FremennikArmour.SPINED) })).open()
    } else {
        FremennikArmour.openMenu(plr, FremennikArmour.SPINED)
    }
}
npc1(FremennikArmour.SKELETAL.npc) {
    val armour = DialogueOption("Ask about skeletal armour") { FremennikArmour.openMenu(it, FremennikArmour.SKELETAL) }
    val bank = DialogueOption(PeerPuzzle.BANK, PeerPuzzle::offerBank)
    val options = if (FremennikTrials.active(plr)) {
        MerchantTrial.menu(plr, targetNpc.id, DialogueOption(PeerPuzzle.OFFER, PeerPuzzle::offer), armour, bank)
    } else listOf(armour, bank)
    plr.newDialogue().npc(targetNpc.id, "What do you have in mind?").options(options).open()
}

/*
 * Using a hide or a part on any of the three craftsmen opens the same menu.
 */
for (maker in FremennikArmour.values()) {
    val materials = setOf(FremennikArmour.DAGANNOTH_HIDE) + maker.pieces.map { it.part }
    for (material in materials) {
        useItem(material).onNpc(maker.npc) { FremennikArmour.openMenu(plr, maker) }
    }
}
