package game.skill.farming.allotment

import game.player.Sound
import game.skill.farming.Farming
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.mob.Player

/**
 * Asks before discarding a living crop, including any produce still available to harvest.
 */
fun digUpAllotment(plr: Player, patch: AllotmentPatch) {
    if (!patch.hasPlant()) {
        plr.newDialogue().text("There aren't any crops in this patch to dig up.").open()
        return
    }

    val action = DigUpAllotmentAction(plr, patch)
    plr.newDialogue()
        .options("Yes, I want to clear it for new crops.", {
            // Closing the dialogue interrupts weak actions, so close it before starting the dig.
            it.overlays.closeWindows()
            it.submitAction(action)
        }, "No, I want to leave it as it is.", {})
        .title("Are you sure you want to dig up this patch?")
        .open()
}

/**
 * Digs twice before clearing the planting shown in the confirmation dialogue.
 *
 * @author lare96
 */
private class DigUpAllotmentAction(plr: Player, private val patch: AllotmentPatch) :
    Action<Player>(plr, ActionType.WEAK) {

    private val start = plr.position
    private val version = patch.plantingVersion
    private val wasReady = patch.harvestReady()

    override fun onProcess() {
        if (!mob.isAlive || mob.position != start) {
            interrupt()
        } else if (!mob.inventory.contains(Farming.SPADE)) {
            mob.sendMessage("You need a spade to dig up this patch.")
            interrupt()
        }
    }

    override fun run(): Boolean {
        val current = Farming.findPatch(patch.location.objectId, mob)
        if (current !== patch || patch.plantingVersion != version || !patch.hasPlant() || patch.dead ||
            patch.harvestReady() != wasReady) {
            mob.sendMessage("The crop has changed. Check the patch before digging again.")
            return true
        }

        if (executions == 2) {
            patch.clear()
            Farming.commit(mob)
            mob.sendMessage("You have successfully cleared this patch for new crops.")
            return true
        }

        if (executions == 0) mob.sendMessage("You start digging the farming patch...")
        mob.animation(Farming.DIG_ANIMATION)
        mob.playSound(Sound.DIGSPADE)
        // Animation 830 lasts one game tick. Allow two extra ticks after the first dig and one after the second.
        delay = if (executions == 0) 3 else 2
        return false
    }
}
