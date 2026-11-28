package game.content.fremennikTrials

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.schedule
import game.content.fremennikTrials.FremennikTrials.Trial
import io.luna.game.action.DeathInterruptible
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Runs the longhall drinking contest and its distraction. The placed object and swapped keg survive logout.
 *
 * @author lare96
 */
object ManniTrial {
    const val MANNI = 1286
    const val WORKMAN = 1287
    const val SALESMAN = 820
    const val PIPE = 4162
    const val KEG = 3711
    const val LOW_ALCOHOL_KEG = 3712
    const val STRANGE_OBJECT = 3713
    const val LIT_OBJECT = 3714
    const val TINDERBOX = 590
    const val OFFER = "Ask about the drinking contest"
    const val ACCEPT = "Yes, I'll enter the contest."
    const val DRINK = "Yes, let's start the contest."
    const val BUY = "Buy the keg for 250 coins."
    private const val PLACED = 1
    private const val MET_SALESMAN = 2
    private const val SWAPPED = 4

    val kegTable = Position(2660, 3676)
    val pipe = Position(2663, 3674)
    val beer = setOf(1917, 3803)
    private val price = Item(995, 250)
    private var Player.strangeObjectExpires by Attr.long().persist("fremennik_strange_object_expires")

    fun active(player: Player): Boolean = FremennikTrials.active(player) &&
        FremennikTrials.trialStage(player, Trial.MANNI) == 1

    fun canTakeKeg(player: Player): Boolean =
        active(player) && !player.inventory.contains(KEG) && !player.bank.contains(KEG)

    fun distracted(player: Player): Boolean = FremennikTrials.bits(player) and PLACED != 0

    fun swapped(player: Player): Boolean = FremennikTrials.bits(player) and SWAPPED != 0

    fun talk(player: Player, npc: Npc) {
        val merchant = MerchantTrial.option(player, MANNI)
        if (FremennikTrials.active(player) && merchant != null) {
            player.newDialogue().npc(MANNI, "What brings you to the longhall?")
                .options(listOf(DialogueOption(OFFER) { offer(it, npc) }, merchant)).open()
        } else {
            offer(player, npc)
        }
    }

    private fun offer(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        when {
            !FremennikTrials.active(player) -> dialogue.npc(MANNI, "You'll find Brundt here in the longhall.")
            FremennikTrials.hasVote(player, Trial.MANNI) -> dialogue.npc(MANNI, "You have my vote, outerlander!")
            !active(player) -> dialogue.npc(MANNI, "Outdrink me and you will have my vote.",
                "Are you game, outerlander?")
                .options(ACCEPT, {
                    if (FremennikTrials.advanceTrial(it, Trial.MANNI, 0, 1)) {
                        it.newDialogue().npc(MANNI, "Take a keg from the table and come back when you're ready.").open()
                    }
                }, "No, thank you.", { it.overlays.closeWindows() })
            !player.inventory.contains(KEG) -> dialogue.npc(MANNI, "Get a keg from the table near the bar first.")
            else -> dialogue.npc(MANNI, "Ready to drink?")
                .options(DRINK, { drink(it, npc) }, "I'm not ready yet.", { it.overlays.closeWindows() })
        }
        dialogue.open()
    }

    fun salesman(player: Player) {
        val dialogue = player.newDialogue()
        if (FremennikTrials.active(player)) {
            val met = FremennikTrials.bits(player) and MET_SALESMAN != 0
            dialogue.npc(SALESMAN, if (met) "Back for my low alcohol beer?" else "I sell beer with very little alcohol.")
            if (active(player)) {
                dialogue.options(BUY, {
                    if (!active(it) || it.inventory.contains(LOW_ALCOHOL_KEG)) return@options
                    if (!it.inventory.hasSpaceFor(Item(LOW_ALCOHOL_KEG))) {
                        it.sendMessage("You need room in your inventory for the keg.")
                    } else if (it.inventory.remove(price)) {
                        it.inventory.add(LOW_ALCOHOL_KEG)
                        FremennikTrials.updateBits(it, MET_SALESMAN, MET_SALESMAN)
                    } else {
                        it.sendMessage("You need 250 coins for the keg.")
                    }
                }, "No, thank you.", { it.overlays.closeWindows() })
            }
        } else {
            dialogue.npc(SALESMAN, "I'm afraid I'm all sold out of poison at the moment.")
        }
        dialogue.open()
    }

    fun giveBeer(player: Player, id: Int, slot: Int) {
        if (player.inventory[slot]?.id != id) return
        if (player.inventory.contains(STRANGE_OBJECT) || player.inventory.contains(LIT_OBJECT)) {
            player.newDialogue().npc(WORKMAN, "You've still got my souvenir from last time.").open()
            return
        }
        player.inventory.set(slot, Item(STRANGE_OBJECT))
        player.newDialogue().npc(WORKMAN, "Thanks for the beer. Take this souvenir I picked up.").open()
    }

    fun light(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != STRANGE_OBJECT || !player.inventory.contains(TINDERBOX)) return
        player.inventory.set(slot, Item(LIT_OBJECT))
        player.strangeObjectExpires = System.currentTimeMillis() + (140..200).random() * 600L
        player.sendMessage("The strange object starts to hiss.")
        player.world.schedule(1) { task ->
            if (player.state != EntityState.ACTIVE || !player.inventory.contains(LIT_OBJECT)) task.cancel()
            else if (expire(player)) task.cancel()
        }
    }

    private fun expire(player: Player): Boolean {
        if (System.currentTimeMillis() < player.strangeObjectExpires) return false
        if (player.inventory.remove(LIT_OBJECT)) {
            player.sendMessage("The strange object goes off in your pack!")
            player.health = (player.health - maxOf(2, player.health / 25)).coerceAtLeast(1)
        }
        return true
    }

    fun place(player: Player) {
        if (!active(player) || expire(player) || !player.inventory.remove(LIT_OBJECT)) return
        FremennikTrials.updateBits(player, PLACED, PLACED)
        player.sendMessage("You put the lit strange object into the longhall pipe.")
    }

    fun swap(player: Player) {
        if (!active(player) || !player.inventory.contains(KEG) || !player.inventory.contains(LOW_ALCOHOL_KEG)) return
        if (player.z != 0 || player.x !in 2655..2662 || player.y !in 3665..3681) {
            player.sendMessage("You can only swap the beer in the longhall.")
        } else if (!distracted(player)) {
            player.newDialogue().npc(MANNI, "Don't let me catch you trying to cheat, outerlander!").open()
        } else if (!swapped(player) && player.inventory.remove(LOW_ALCOHOL_KEG)) {
            FremennikTrials.updateBits(player, SWAPPED, SWAPPED)
            player.sendMessage("A loud bang from the pipe distracts the revellers.")
            player.sendMessage("You refill the trial keg with low alcohol beer.")
        }
    }

    private fun drink(player: Player, npc: Npc) {
        if (!active(player) || !player.inventory.contains(KEG) || player.isLocked ||
            !player.position.isWithinDistance(npc.position, 3)) return
        player.overlays.closeWindows()
        player.submitAction(object : LockedAction(player), DeathInterruptible {
            override fun onLock() {
                npc.animation(Animation(1327))
                mob.walking.clear()
            }

            override fun run(): Boolean {
                if (!mob.isAlive || !active(mob)) return true
                if (executions == 4) mob.animation(Animation(1330))
                if (executions < 6) return false
                if (!mob.inventory.remove(KEG)) return true
                if (swapped(mob) && FremennikTrials.advanceTrial(mob, Trial.MANNI, 1, Trial.MANNI.passed)) {
                    FremennikTrials.updateBits(mob, PLACED or MET_SALESMAN or SWAPPED, 0)
                    mob.sendMessage("Manni concedes the contest and promises you his vote.")
                } else {
                    mob.sendMessage("The full keg is too much for you. Manni wins the contest.")
                }
                return true
            }
        })
    }
}
