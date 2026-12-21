package game.skill.magic.chargeOrb

import api.predef.*
import api.predef.ext.*
import game.content.randomEvents.RandomEvents
import game.player.Animations
import game.skill.magic.Magic
import game.skill.magic.Magic.castDelay
import io.luna.game.action.impl.QueuedAction
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.net.client.ClientPacketValidator
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

/**
 * Charges an orb through the existing queued spell action and one-tick completion delay.
 *
 * Requirements are checked both before casting and at completion, including staff and combination-rune
 * substitutions. Normal casts replace the unpowered orb in its existing slot before consuming the verified
 * rune costs, so a full inventory cannot lose the product. Administrator/beta requirement bypasses retain
 * their existing free-cast behavior, but still require output space. Inactive or dead players cannot complete
 * the delayed cast, and the cast lock is released even when completion fails.
 * A ready general random event can interrupt a valid initial cast before locking or using supplies.
 *
 * @author lare96
 */
class ChargeOrbAction(plr: Player, val type: ChargeOrbType, private val altar: GameObject) : QueuedAction<Player>(plr, plr.castDelay, 5) {

    companion object {

        /**
         * The unpowered orb item id.
         */
        const val UNPOWERED_ORB = 567
    }

    private fun canReachAltar(): Boolean = altar.id == type.objectId &&
        ClientPacketValidator.reaches(mob, altar, InteractionPolicy.STANDARD_LINE_OF_SIGHT)

    override fun execute() {
        if (!canReachAltar()) return
        if (Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR) != null) {
            if (RandomEvents.offerGeneral(mob)) return
            mob.lock()
            val lockRevision = mob.actionLockRevision
            world.scheduleOnce(1) {
                if (mob.actionLockRevision != lockRevision) return@scheduleOnce
                try {
                    if (mob.state == EntityState.ACTIVE && mob.health > 0 && canReachAltar()) completeCast()
                } finally {
                    if (mob.actionLockRevision == lockRevision) mob.unlock()
                }
            }
        }
    }

    /**
     * Revalidates current spell costs and awards experience only after the product is stored successfully.
     */
    private fun completeCast() {
        val removeItems = Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR) ?: return
        if (!mob.inventory.containsAll(removeItems)) return
        if (removeItems.any { it.id == UNPOWERED_ORB }) {
            if (!mob.inventory.replace(UNPOWERED_ORB, type.chargedOrb)) return
            mob.inventory.removeAll(removeItems.filterNot { it.id == UNPOWERED_ORB })
        } else if (!mob.inventory.add(Item(type.chargedOrb))) {
            return
        }
        mob.magic.addExperience(type.xp)
        mob.animation(Animations.CHARGE_ORB)
        mob.graphic(Graphic(type.graphic, 100))
        mob.playSound(type.sound)
        mob.sendMessage("You charge the orb and place it in your inventory.")
        mob.tabs.show(TabIndex.MAGIC)
    }
}
