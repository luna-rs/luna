package game.content.murderMystery

import engine.spawn.PersistentGroundItem
import game.player.Messages
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * Handles the physical clues and the flour, flypaper and fingerprint interactions.
 *
 * @author lare96
 */
object MurderEvidence {
    const val FLOUR_BARREL = 2662
    const val SACKS = 2663
    const val DOG_GATE_WEST = 2665
    const val DOG_GATE_EAST = 2664
    const val WINDOW = 2666

    const val EMPTY_POT = 1931
    const val FLOUR = 1933
    const val FLYPAPER = 1811
    const val POISON_POT = 1812
    const val DAGGER = 1813
    const val DUSTED_DAGGER = 1814
    const val KILLER_PRINT = 1815
    const val UNKNOWN_PRINT = 1822

    const val TAKE_PAPER = "Yes, it might be useful."

    val flourBarrelTile = Position(2735, 3582)
    val sacksTile = Position(2732, 3582)
    val windowTile = Position(2748, 3577)
    val daggerTile = Position(2746, 3578)
    val poisonPotTile = Position(2747, 3579)

    internal val caseItems = 1796..1822
    val threadIds = listOf(1808, 1809, 1810)

    fun owns(player: Player, id: Int) =
        player.inventory.contains(id) || player.bank.contains(id) || player.equipment.contains(id)

    internal fun hasDagger(player: Player) = owns(player, DAGGER) || owns(player, DUSTED_DAGGER)

    internal fun searchBarrel(player: Player, suspect: Sinclair) {
        if (!allowsSearch(player)) return
        val dusted = suspect.dusted
        if (owns(player, suspect.possession) || owns(player, dusted)) {
            player.sendMessage("You already have ${suspect.displayName}'s silver item.")
            return
        }
        if (take(player, suspect.possession)) {
            player.newDialogue().text("You find a silver item belonging to ${suspect.displayName}.").open()
        }
    }

    internal fun fillPot(player: Player) {
        val inv = player.inventory
        if (!inv.remove(EMPTY_POT)) {
            player.sendMessage("The barrel is full of finely sifted flour. You need an empty pot to take some.")
            return
        }
        inv.add(FLOUR)
        player.sendMessage("You take some flour from the barrel.")
    }

    internal fun searchSacks(player: Player) {
        if (!allowsSearch(player)) return
        player.newDialogue().text("There is some flypaper in the sacks.")
            .options(TAKE_PAPER, {
                if (MurderMystery.investigating(it) && take(it, FLYPAPER)) {
                    it.sendMessage("You take a piece of flypaper. There is still plenty left.")
                }
            }, "Leave it there.", {}).open()
    }

    internal fun searchWindow(player: Player) {
        if (!allowsSearch(player)) return
        val suspect = MurderMystery.culprit(player) ?: return
        if (owns(player, suspect.thread)) {
            player.sendMessage("You already have the thread from the window.")
            return
        }
        if (take(player, suspect.thread)) {
            MurderMystery.recordThread(player)
            player.newDialogue().text("A loose nail has caught some coloured thread.",
                "You take the thread from the study window.").open()
        }
    }

    internal fun investigateDog(player: Player) {
        if (!allowsSearch(player)) return
        player.newDialogue().text("The guard dog barks as you approach the gate.",
            "An intruder could not have passed it without being heard.").open()
    }

    internal fun inspectClaim(player: Player, suspect: Sinclair) {
        if (!allowsSearch(player)) return
        if (MurderMystery.poisonProgress(player) < MurderMystery.SUSPECT_INTERVIEWED) {
            player.sendMessage("You see the ${suspect.location}.")
            return
        }
        val culprit = MurderMystery.culprit(player) == suspect
        if (culprit) MurderMystery.recordPoisonProgress(player, MurderMystery.POISON_DISPROVED)
        player.newDialogue().text(if (culprit) suspect.incriminatingClue else suspect.innocentClue).open()
    }

    fun isSceneEvidence(item: GroundItem): Boolean =
        item is PersistentGroundItem && (item.id == DAGGER && item.position == daggerTile ||
            item.id == POISON_POT && item.position == poisonPotTile)

    fun takeFromScene(player: Player, item: GroundItem): Boolean {
        if (!isSceneEvidence(item)) return false
        if (item.state != EntityState.ACTIVE || !player.isAlive) return true
        if (MurderMystery.stage(player) == MurderMystery.COMPLETE) {
            player.sendMessage("The guards need this as evidence.")
            return true
        }
        if (owns(player, item.id) || item.id == DAGGER && owns(player, DUSTED_DAGGER)) {
            player.sendMessage("You already have that evidence.")
            return true
        }
        // Keep the scene intact so each investigator can collect a copy of the clue.
        if (take(player, item.id)) {
            player.playSound(Sound.PICKUP_ITEM)
            val message = if (item.id == DAGGER) "The dagger looks too flimsy to have killed Lord Sinclair."
                          else "It smells as though Lord Sinclair drank from this before he died."
            player.newDialogue().text(message).open()
        }
        return true
    }

    internal fun dust(player: Player, id: Int) {
        if (!MurderMystery.investigating(player)) return
        val inv = player.inventory
        if (!inv.contains(FLOUR) || !inv.contains(id)) return
        inv.remove(FLOUR)
        inv.remove(id)
        inv.add(EMPTY_POT)
        inv.add(id + 1)
        player.sendMessage("You dust the evidence with a thin layer of flour.")
    }

    internal fun liftPrint(player: Player, id: Int, print: Int) {
        if (!MurderMystery.investigating(player)) return
        val inv = player.inventory
        if (!inv.contains(FLYPAPER) || !inv.contains(id)) return
        inv.remove(FLYPAPER)
        inv.remove(id)
        inv.add(id - 1)
        inv.add(print)
        player.sendMessage("You lift the fingerprint with the flypaper.")
    }

    internal fun compare(player: Player, suspect: Sinclair) {
        if (!MurderMystery.investigating(player)) return
        val inv = player.inventory
        if (!inv.contains(UNKNOWN_PRINT) || !inv.contains(suspect.print)) return
        if (MurderMystery.culprit(player) == suspect) {
            inv.remove(UNKNOWN_PRINT)
            inv.add(KILLER_PRINT)
            MurderMystery.recordPrint(player)
            player.sendMessage("The fingerprints are an exact match to ${suspect.displayName}'s.")
        } else {
            inv.remove(suspect.print)
            player.sendMessage("The prints do not match. You discard ${suspect.displayName}'s print.")
        }
    }

    private fun take(player: Player, id: Int): Boolean {
        if (!player.inventory.hasSpaceFor(Item(id))) {
            player.sendMessage(Messages.inventoryFull())
            return false
        }
        player.inventory.add(id)
        return true
    }

    private fun allowsSearch(player: Player): Boolean {
        if (MurderMystery.investigating(player)) return true
        player.sendMessage("You need the guards' permission to investigate.")
        return false
    }
}
