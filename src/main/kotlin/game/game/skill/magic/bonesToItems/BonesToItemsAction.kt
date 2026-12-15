package game.skill.magic.bonesToItems

import api.predef.*
import api.predef.ext.*
import game.content.randomEvents.RandomEvents
import game.player.Animations
import game.player.Sound
import game.skill.magic.Magic
import game.skill.magic.Magic.castDelay
import io.luna.game.action.impl.QueuedAction
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.block.Graphic

/**
 * Converts every carried normal bone into the selected food through the existing queued spell.
 *
 * The bone requirement validates that there is an input; it is converted in place rather than consumed
 * as an additional spell cost. Current level, bones, staff/combination substitutions, and rune supplies
 * are rechecked after the one-tick cast delay. Experience and effects require a successful conversion.
 * Beta/administrator rune bypasses still require bones. Inactive/dead players cannot complete the cast,
 * and the cast lock is released even if completion fails.
 * Lost City's Bones to Bananas event offer precedes the cast lock and any bone or rune consumption.
 *
 * @author lare96
 */
class BonesToItemsAction(plr: Player, val type: BonesToItemsType) :
    QueuedAction<Player>(plr, plr.castDelay, 3) {

    companion object {

        /**
         * The item id of bones.
         */
        val BONES = 526
    }

    override fun execute() {
        if (Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR) == null || !mob.inventory.contains(BONES)) return
        if (type == BonesToItemsType.BANANAS && RandomEvents.offerGeneral(mob)) return
        mob.lock()
        val lockRevision = mob.actionLockRevision
        world.scheduleOnce(1) {
            if (mob.actionLockRevision != lockRevision) return@scheduleOnce
            try {
                if (mob.state == EntityState.ACTIVE && mob.health > 0) completeCast()
            } finally {
                if (mob.actionLockRevision == lockRevision) mob.unlock()
            }
        }
    }

    /**
     * Revalidates the delayed conversion, keeping the bone input separate from the actual rune cost.
     */
    private fun completeCast() {
        val removeItems = Magic.checkRequirements(mob, type.level, type.requirements, spellbook = Spellbook.REGULAR) ?: return
        if (!mob.inventory.contains(BONES) || !mob.inventory.containsAll(removeItems)) return
        if (mob.inventory.replaceAll(BONES, type.id) < 1) return
        mob.inventory.removeAll(removeItems.filterNot { it.id == BONES })
        mob.animation(Animations.BONES_TO_ITEMS)
        mob.graphic(Graphic(141, 100))
        mob.playSound(Sound.BONES_TO_BANANAS_ALL)
        mob.magic.addExperience(type.xp)
    }
}
