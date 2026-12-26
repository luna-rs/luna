package game.content.rovingElves

import game.content.quests.QuestGates
import game.content.rovingElves.RovingElves as Quest
import game.content.tirannwn.CrystalElves
import game.content.tirannwn.CrystalElves.ISLWYN
import game.item.teleport.TeleportCrystal.ELUNED_ISAFDAR
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Islwyn's request and reward choices and Eluned's seed chant.
 *
 * @author lare96
 */
object ElvenDialogue {
    const val CONFESS = "I moved Glarial's ashes."
    const val HELP = "Let me put things right."
    const val BOW = "The crystal bow, please."
    const val SHIELD = "The crystal shield, please."

    private fun near(player: Player, npc: Npc) = player.isAlive && npc.state == EntityState.ACTIVE &&
        player.position.isWithinDistance(npc.position, 3)

    fun islwyn(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val canTrade = !QuestGates.enabled()
        if (canTrade && stage == 0 && !Quest.canStart(player)) {
            CrystalElves.talkToIslwyn(player)
            return
        }
        val chat = player.newDialogue()
        when (stage) {
            0 -> if (!Quest.canStart(player)) {
                chat.npc(ISLWYN, "My grandmother's grave is far from here,",
                    "yet even here I can feel her unease.")
            } else {
                chat.npc(ISLWYN, "Someone took my grandmother's ashes from her tomb.",
                    "Do you know what became of Glarial?")
                    .options(CONFESS, {
                        it.newDialogue()
                            .player("I took them under the falls, to Baxtorian's home.")
                            .npc(ISLWYN, "You found a way in? We wanted them to rest together.",
                                "But we never consecrated her new grave.")
                            .options(HELP, { helper ->
                                if (near(helper, npc) && Quest.canStart(helper)) {
                                    Quest.advance(helper, 0, Quest.ACCEPTED)
                                    helper.sendMessage("Speak to Eluned about consecrating Glarial's grave.")
                                }
                            }, "I'll leave that to you.", {}).open()
                    }, "I know nothing about it.", {
                        it.newDialogue().npc(ISLWYN, "Then let me grieve in peace.").open()
                    }, if (canTrade) "Show me your crystal equipment." else "I'll leave you alone.", {
                        if (canTrade) CrystalElves.talkToIslwyn(it)
                    })
            }
            Quest.ACCEPTED -> chat.npc(ISLWYN, "Eluned knows the rites for a burial.", "Please ask her what we must do.")
            Quest.HUNT -> chat.npc(ISLWYN, "Eluned can help with the seed.", "The giant still guards the old tomb.")
            Quest.PLANTED -> chat.npc(ISLWYN, "For the first time in years I can feel her at peace.",
                "Take one of these in thanks. Each has 500 charges left.")
                .options(BOW, { if (near(it, npc)) Quest.finish(it, Quest.BOW) },
                    SHIELD, { if (near(it, npc)) Quest.finish(it, Quest.SHIELD) }, "I'll decide later.", {})
            else -> return
        }
        if (canTrade && stage in Quest.ACCEPTED..Quest.HUNT) {
            chat.options("Show me your crystal equipment.", { CrystalElves.talkToIslwyn(it) }, "Thank you.", {})
        }
        chat.open()
    }

    fun eluned(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.ACCEPTED -> chat.npc(ELUNED_ISAFDAR, "The seed that guards a grave knows the spirit",
                "buried there. For Glarial we must use her own seed.")
                .npc(ELUNED_ISAFDAR, "Defeat the moss giant in her old tomb.",
                    "Bring me its grey seed and I'll sing it back to life.")
                .onLastOpen { if (near(it, npc)) Quest.advance(it, Quest.ACCEPTED, Quest.HUNT) }
            Quest.HUNT -> when {
                player.inventory.contains(Quest.ENCHANTED) -> chat.npc(ELUNED_ISAFDAR,
                    "Plant the glowing seed beside the chalice.", "Take a spade with you.")
                player.bank.contains(Quest.ENCHANTED) -> chat.npc(ELUNED_ISAFDAR, "Your enchanted seed is in the bank.")
                player.inventory.contains(Quest.SEED) -> chat.npc(ELUNED_ISAFDAR,
                    "I recognise this seed. Listen closely.")
                    .npc(ELUNED_ISAFDAR, "The song has woken it. Take a spade and plant it",
                        "beside Glarial's ashes under the waterfall.")
                    .onLastOpen {
                        if (near(it, npc) && Quest.stage(it) == Quest.HUNT && !Quest.owns(it, Quest.ENCHANTED) &&
                            it.inventory.replace(Quest.SEED, Quest.ENCHANTED)) {
                            it.sendMessage("Eluned returns the consecration seed. It glows in your hand.")
                        }
                    }
                player.bank.contains(Quest.SEED) -> chat.npc(ELUNED_ISAFDAR, "Bring me the grey seed from your bank.")
                else -> chat.npc(ELUNED_ISAFDAR, "Look for the moss giant in Glarial's old tomb.",
                    "If you've lost the seed, the guardian will have another.")
            }
            Quest.PLANTED -> chat.npc(ELUNED_ISAFDAR, "The seed has taken root. Go and tell Islwyn.")
            else -> chat.npc(ELUNED_ISAFDAR, "I travel with Islwyn. He's looking for news of his grandmother.")
        }
        chat.open()
    }
}
