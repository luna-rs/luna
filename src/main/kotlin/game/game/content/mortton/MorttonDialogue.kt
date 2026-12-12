package game.content.mortton

import api.predef.*
import game.content.mortton.ShadesOfMortton as Quest
import game.npc.spawn.GeneralStore
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Razmire, Ulsquire and the Apothecary's conversations about the Mort'ton investigation.
 *
 * @author lare96
 */
object MorttonDialogue {
    const val GENERAL_STORE = "Razmire General Store."
    const val BUILDERS_STORE = "Razmire Builders Merchants."
    const val GENERAL = "Can I see your general supplies?"
    const val BUILDERS = "Can I see your building supplies?"
    const val SHADOWS = "What are those shadow creatures?"
    const val ACCEPT = "I'll deal with the five shades."
    const val SHOW_REMAINS = "I brought the five shade remains."
    const val TEMPLE = "What do you know about the temple?"
    const val OIL = "What should I do when the temple is repaired?"
    const val TRADE_DIARY = "Trade the diary for Herblore training."
    private const val OIL_GIVEN = 1 shl 28
    private const val DIARY_TRADED = 1 shl 30
    private const val REMAINS = ShadeRewards.LOAR_REMAINS

    fun talk(player: Player, npc: Npc, razmire: Boolean) {
        val stage = Quest.stage(player)
        if (!MorttonSerum.cured(player, razmire)) {
            if (razmire) stores(player, npc, "The shopkeeper gestures toward the shelves and the building supplies.")
            else player.newDialogue().npc(npc.id, "Mrrgh...").open()
            return
        }
        MorttonSerum.showCured(npc, if (razmire) Quest.RAZMIRE else Quest.ULSQUIRE)
        if (razmire) razmire(player, npc, stage) else ulsquire(player, npc, stage)
    }

    private fun razmire(player: Player, npc: Npc, stage: Int) {
        when (stage) {
            Quest.MADE_SERUM -> player.newDialogue()
                .npc(npc.id, "Your serum has cleared my head. What do you need?")
                .options(SHADOWS, { askAboutShades(it, npc) },
                    GENERAL, { openStore(it, npc, GENERAL_STORE) },
                    BUILDERS, { openStore(it, npc, BUILDERS_STORE) }, "Nothing right now.", {}).open()
            Quest.FIVE_SHADES -> {
                if (!player.inventory.contains(Item(REMAINS, 5))) {
                    stores(player, npc, "I'll need to see all five sets of remains before I can study them.")
                    return
                }
                player.newDialogue().npc(npc.id, "Have you brought the remains for my investigation?")
                    .options(SHOW_REMAINS, { takeRemains(it, npc) },
                        GENERAL, { openStore(it, npc, GENERAL_STORE) },
                        BUILDERS, { openStore(it, npc, BUILDERS_STORE) }, "Nothing right now.", {}).open()
            }
            in Quest.HUNTING until Quest.FIVE_SHADES ->
                stores(player, npc, "Bring me the remains once you've dealt with all five shades.")
            Quest.CREMATED, Quest.COMPLETE ->
                stores(player, npc, "The entrance to the shade catacombs lies north of my shop. Bring a shade key.")
            else -> stores(player, npc, "What can I get for you?")
        }
    }

    private fun takeRemains(player: Player, npc: Npc) {
        player.newDialogue().npc(Quest.RAZMIRE, "Good work. I'll keep two samples.").npc(Quest.RAZMIRE,
            "Take another to Ulsquire. He may know how to put the spirits to rest.")
            .then {
                if (near(it, npc) && Quest.stage(it) == Quest.FIVE_SHADES &&
                    it.inventory.contains(Item(REMAINS, 5)) && it.inventory.remove(Item(REMAINS, 2))) {
                    Quest.advance(it, Quest.FIVE_SHADES, Quest.HELPED_RAZMIRE)
                }
            }.open()
    }

    private fun stores(player: Player, npc: Npc, greeting: String) {
        player.newDialogue().npc(npc.id, greeting)
            .options(GENERAL, { openStore(it, npc, GENERAL_STORE) },
                BUILDERS, { openStore(it, npc, BUILDERS_STORE) }, "Nothing right now.", {}).open()
    }

    private fun openStore(player: Player, npc: Npc, shop: String) {
        if (near(player, npc)) GeneralStore.open(player, shop)
    }

    private fun askAboutShades(player: Player, npc: Npc) {
        player.newDialogue().npc(Quest.RAZMIRE, "Those spirits won't leave the living in peace.",
            "Defeat five Loar Shades and bring me their remains. I want to study them.")
            .options(ACCEPT, {
                if (near(it, npc) && Quest.advance(it, Quest.MADE_SERUM, Quest.HUNTING)) {
                    it.sendMessage("Razmire asks you to bring back five Loar remains.")
                }
            }, "I'll come back later.", {}).open()
    }

    private fun ulsquire(player: Player, npc: Npc, stage: Int) {
        val chat = player.newDialogue()
        when (stage) {
            Quest.HELPED_RAZMIRE -> {
                if (REMAINS !in player.inventory) {
                    chat.npc(Quest.ULSQUIRE, "Bring me one of the shade remains and I'll take a look.")
                } else {
                    chat.npc(Quest.ULSQUIRE, "Razmire sent you?")
                        .npc(Quest.ULSQUIRE, "Let me examine one of those remains.").then {
                        if (near(it, npc) && Quest.stage(it) == Quest.HELPED_RAZMIRE && it.inventory.remove(REMAINS)) {
                            Quest.advance(it, Quest.HELPED_RAZMIRE, Quest.HELPED_ULSQUIRE)
                        }
                    }
                }
            }
            Quest.HELPED_ULSQUIRE, Quest.LEARNED_ABOUT_TEMPLE ->
                chat.npc(Quest.ULSQUIRE, "The dead here can find peace through a holy cremation.")
                    .options(TEMPLE, { explainTemple(it, npc) }, "I'll look around.", {})
            Quest.REPAIRING, Quest.CAN_LIGHT_ALTAR ->
                chat.npc(Quest.ULSQUIRE, "The builders at Flamtaer are making progress.")
                    .options(OIL, { offerOil(it, npc) }, "I'll get back to it.", {})
            Quest.BLESSED_OIL -> chat.npc(Quest.ULSQUIRE, "Treat some logs with sacred oil before using them on a pyre.")
            Quest.MADE_PYRE_LOGS, Quest.LOADED_PYRE ->
                chat.npc(Quest.ULSQUIRE, "Put the logs on the pyre, then add the remains and light it.")
            Quest.CREMATED -> chat.npc(Quest.ULSQUIRE, "You laid the shade to rest.")
                .npc(Quest.ULSQUIRE, "Now we know what to do for the others.")
                .then { if (near(it, npc)) Quest.finish(it) }
            Quest.COMPLETE -> chat.npc(Quest.ULSQUIRE, "The village owes you a great deal. Thank you again.")
            else -> chat.npc(Quest.ULSQUIRE, "I teach here in Mort'ton. The mist and the shades have harmed our village.")
        }
        chat.open()
    }

    private fun explainTemple(player: Player, npc: Npc) {
        player.newDialogue().npc(Quest.ULSQUIRE, "The old Flamtaer temple was dedicated to elemental fire.",
            "Repair it with planks, swamp paste and limestone bricks. Razmire stocks those.")
            .npc(Quest.ULSQUIRE,
            "When the altar is working, its flame can sanctify olive oil for the funeral rites.")
            .then { if (near(it, npc)) Quest.advance(it, Quest.HELPED_ULSQUIRE, Quest.LEARNED_ABOUT_TEMPLE) }.open()
    }

    private fun offerOil(player: Player, npc: Npc) {
        player.newDialogue().npc(Quest.ULSQUIRE, "Once you have helped repair the temple, try blessing olive oil in the fire.")
            .then {
                if (near(it, npc) && !Quest.hasFlag(it, OIL_GIVEN) && it.inventory.add(Item(MorttonSerum.OLIVE_OIL))) {
                    Quest.setFlag(it, OIL_GIVEN)
                    it.sendMessage("Ulsquire gives you a vial of olive oil.")
                }
            }.open()
    }

    fun showDiary(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        when {
            Quest.hasFlag(player, DIARY_TRADED) -> chat.npc(Quest.APOTHECARY, "You've already given me a copy. Thank you.")
            Quest.stage(player) < Quest.MADE_SERUM -> chat.npc(Quest.APOTHECARY, "I recognise Herbi's notes.",
                "Fyrneght is his name for ashes. Try mixing it with tarromin in a vial of water.",
                "Once you've tried the recipe, I can give you some training in exchange for the diary.")
            else -> chat.npc(Quest.APOTHECARY, "May I pass these notes to the other researchers in Varrock?")
                .options(TRADE_DIARY, {
                    if (near(it, npc) && !Quest.hasFlag(it, DIARY_TRADED) && it.inventory.remove(Quest.DIARY)) {
                        Quest.setFlag(it, DIARY_TRADED)
                        it.herblore.addExperience(335.0)
                        it.sendMessage("The Apothecary shares some of his Herblore knowledge.")
                    }
                }, "I'll keep it for now.", {})
        }
        chat.open()
    }

    private fun near(player: Player, npc: Npc): Boolean =
        player.isAlive && npc.state == EntityState.ACTIVE && npc.position.isWithinDistance(player.position, 4)
}
