package game.content.christmasCrisis

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.content.christmasCrisis.ChristmasCrisis.Stage
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks the real secret and resolves the original and forged scroll hand-ins.
 *
 * @author lare96
 */
internal object ChristmasEnding {
    const val SECRET = 7984
    const val FORGERY = 7988
    private const val SILK = 950
    private const val AGGIE = 922
    private val santaRewards = listOf(Item(1050), Item(7982))
    private val antiSantaRewards = listOf(Item(7981), Item(7983))
    private var Player.discoveredSecret by Attr.boolean().persist("christmas_secret_discovered")
    private var Player.originalGivenToAggie by Attr.boolean().persist("christmas_original_given_to_aggie")

    fun hasDiscoveredSecret(player: Player): Boolean = player.discoveredSecret

    fun hasGivenOriginalToAggie(player: Player): Boolean = player.originalGivenToAggie

    fun giveSecret(player: Player, message: String): Boolean {
        if (hasGivenOriginalToAggie(player)) return false
        if (player.inventory.contains(SECRET) || player.bank.contains(SECRET)) return true
        val secret = Item(SECRET)
        if (!player.inventory.add(secret)) {
            player.sendMessage("Make room in your inventory for the Christmas secret.")
            return false
        }
        player.discoveredSecret = true
        player.newDialogue().give(secret, message, false).open()
        return true
    }

    fun recoverEscapedSecret(player: Player) {
        if (player.itemTracker.contains(SECRET)) return
        if (player.inventory.add(Item(SECRET))) {
            player.discoveredSecret = true
            player.sendMessage("You recover the Christmas secret.")
        } else {
            player.sendMessage("Make room in your inventory and return to the cellar table for the Christmas secret.")
        }
    }

    fun canForge(player: Player): Boolean =
        ChristmasCrisis.isAvailable() && ChristmasCrisis.stage(player) == Stage.ALLIED_WITH_ANTI_SANTA

    fun offerForgery(player: Player, npc: Npc) {
        if (!canForge(player)) return
        val dialogue = player.newDialogue()
        if (hasGivenOriginalToAggie(player)) {
            dialogue.player("Could I get another copy of the scroll?")
        } else {
            dialogue.player("Could you make me a copy of this scroll?")
                .npc(AGGIE, QUIZZICAL, "A forgery, is it? I'll need the scroll and six pieces of silk.")
                .npc(AGGIE, NEUTRAL, "I'll take the original and make sure Anti-santa gets it back safe and sound.")
        }
        dialogue.then { forge(it, npc) }.open()
    }

    private fun forge(player: Player, npc: Npc) {
        if (!canForge(player) || !near(player, npc)) return
        val inventory = player.inventory
        val silk = Item(SILK, 6)
        val forgery = Item(FORGERY)
        val ownsForgery = player.itemTracker.contains(FORGERY)
        when {
            hasGivenOriginalToAggie(player) && ownsForgery ->
                player.newDialogue().npc(AGGIE, "I've made you one already, dear.").open()
            hasGivenOriginalToAggie(player) -> {
                if (inventory.add(forgery)) {
                    player.newDialogue().give(forgery, "Aggie gives you another copy.", false).open()
                } else {
                    player.sendMessage("Make room in your inventory for the forgery.")
                }
            }
            !inventory.contains(SECRET) || !inventory.contains(silk) ->
                player.newDialogue().npc(AGGIE, "Bring me the original scroll and six pieces of silk.").open()
            inventory.updateAll(if (ownsForgery) emptyList() else listOf(forgery), listOf(Item(SECRET), silk)) -> {
                player.originalGivenToAggie = true
                if (ownsForgery) {
                    player.newDialogue().npc(AGGIE, "I'll keep the original. You can use the copy you already have.").open()
                } else {
                    player.newDialogue().give(forgery, "Aggie keeps the original and hands you the forgery.", false).open()
                }
            }
        }
    }

    fun offerHandIn(player: Player, sponsor: Int): Boolean {
        val stage = ChristmasCrisis.stage(player)
        if (stage != Stage.DEFEATED_ANTI_SANTA && stage != Stage.ALLIED_WITH_ANTI_SANTA &&
            stage != Stage.RETURN_SECRET_AFTER_ESCAPE) return false
        val committed = hasGivenOriginalToAggie(player)
        val carryingForgery = player.inventory.contains(FORGERY)
        if (stage == Stage.ALLIED_WITH_ANTI_SANTA && carryingForgery && !committed) {
            player.newDialogue().player(NEUTRAL,
                "I should take the original and six pieces of silk to Aggie first.").open()
            return true
        }
        val hasReal = !committed && player.inventory.contains(SECRET)
        val hasFake = stage == Stage.ALLIED_WITH_ANTI_SANTA && committed && carryingForgery
        if (!hasReal && !hasFake) return false
        val dialogue = player.newDialogue().npc(sponsor, WORRIED, "Have you found my Christmas secret?")
        if (hasFake) {
            dialogue.options("Give him the forgery.", { returnForgery(it, sponsor) }, "Keep it for now.", { keepScrolls(it, sponsor) })
        } else {
            dialogue.options("Give him the Christmas secret.", { returnReal(it, sponsor) }, "Keep it for now.", { keepScrolls(it, sponsor) })
        }
        dialogue.open()
        return true
    }

    private fun keepScrolls(player: Player, sponsor: Int) {
        player.newDialogue().player(NEUTRAL, "Nope, haven't heard anything.")
            .npc(sponsor, WORRIED, "Hurry up, will you?! Christmas is at stake here.").open()
    }

    private fun returnReal(player: Player, sponsor: Int) {
        val stage = ChristmasCrisis.stage(player)
        if (stage != Stage.ALLIED_WITH_ANTI_SANTA && stage != Stage.DEFEATED_ANTI_SANTA &&
            stage != Stage.RETURN_SECRET_AFTER_ESCAPE) return
        if (hasGivenOriginalToAggie(player)) return
        val inventory = player.inventory
        if (!inventory.contains(SECRET) || inventory.contains(FORGERY)) return
        val handIn = listOf(Item(SECRET))
        if (inventory.computeRemainingSize() + handIn.size < santaRewards.size) {
            player.sendMessage("Make room for your rewards before handing over the scroll.")
            return
        }
        if (!ChristmasCrisis.complete(player, Stage.SIDED_WITH_SANTA)) return
        check(inventory.updateAll(santaRewards, handIn))
        player.newDialogue().npc(sponsor, HAPPY, "My Christmas secret! You got it back. Christmas is saved!")
            .then { presentCompletion(it, santaRewards[0].id, "Santa hat", "Candy cane cape") }.open()
    }

    private fun returnForgery(player: Player, sponsor: Int) {
        if (!canForge(player) || !hasGivenOriginalToAggie(player) || !player.inventory.remove(Item(FORGERY))) return
        ChristmasCrisis.advance(player, Stage.FORGERY_DELIVERED)
        player.newDialogue().npc(sponsor, HAPPY, "My Christmas secret! You got it back. Christmas is saved!")
            .player(NEUTRAL, "I'd better let Anti-Santa know the forgery worked.").open()
    }

    fun finishAntiSanta(player: Player, npc: Npc) {
        if (ChristmasCrisis.stage(player) != Stage.FORGERY_DELIVERED) return
        player.newDialogue().player("Santa believed it. He thinks he's got the real secret.")
            .npc(npc.id, HAPPY, "I knew I could count on you. Thanks for seeing it through.")
            .npc(npc.id, HAPPY, "And unlike Santa, I'll actually give you something for your trouble.")
            .then { grantAntiSantaRewards(it, npc) }.open()
    }

    private fun grantAntiSantaRewards(player: Player, npc: Npc) {
        if (ChristmasCrisis.stage(player) != Stage.FORGERY_DELIVERED || !near(player, npc)) return
        val inventory = player.inventory
        val handIn = if (inventory.contains(SECRET)) listOf(Item(SECRET)) else emptyList()
        if (inventory.computeRemainingSize() + handIn.size < antiSantaRewards.size) {
            player.sendMessage("Make room in your inventory for Anti-Santa's rewards.")
            return
        }
        if (!ChristmasCrisis.complete(player, Stage.SIDED_WITH_ANTI_SANTA)) return
        check(inventory.updateAll(antiSantaRewards, handIn))
        presentCompletion(player, antiSantaRewards[0].id, "Black santa hat", "Candy cane cape (a)")
    }

    private fun presentCompletion(player: Player, hat: Int, hatName: String, capeName: String) {
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Christmas Crisis!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, hat))
                plr.sendText(hatName, 12150)
                plr.sendText(capeName, 12151)
                plr.sendText("${ChristmasCrisis.COMPLETION_POINTS} Quest Point", 12152)
                for (line in 12153..12155) plr.sendText("", line)
            }
        })
    }

    fun read(player: Player) {
        player.newDialogue().text("The scroll is sealed. Its contents are a Christmas secret.").open()
    }

    private fun near(player: Player, npc: Npc): Boolean =
        player.z == npc.z && player.position.isWithinDistance(npc.position, 3)
}
