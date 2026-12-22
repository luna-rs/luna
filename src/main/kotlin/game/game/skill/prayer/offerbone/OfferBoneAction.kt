package game.skill.prayer.offerbone

import api.bot.isRealBot
import api.predef.*
import api.predef.ext.*
import engine.bot.economy.BotProductionMetrics
import game.content.randomEvents.RandomEvents
import game.player.Animations
import game.player.Sound
import game.skill.prayer.Bone
import io.luna.game.action.impl.ItemContainerAction.InventoryAction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * Offers bones at the level 38 Wilderness chaos altar until the player runs out or is interrupted.
 *
 * Every offering awards [EXP_MULTIPLIER] times the burying experience, and has a [SPARE_CHANCE] chance to leave the
 * bone in the inventory.
 *
 * @param plr The player offering bones.
 * @param bone The type of bone to offer.
 * @param rollSpared Decides whether an offering leaves its bone in the inventory.
 * @author cbartram
 */
class OfferBoneAction(plr: Player,
                      val bone: Bone,
                      private val rollSpared: () -> Boolean = { rand(SPARE_CHANCE) }) :
    InventoryAction(plr, false, DELAY, Int.MAX_VALUE) {

    companion object {

        /**
         * The chaos altar object. Temples outside the Wilderness use the same id, see [ALTAR_POSITION].
         */
        const val ALTAR = 411

        /**
         * Where the only chaos altar that accepts bones stands.
         */
        val ALTAR_POSITION = Position(2947, 3820)

        /**
         * Ticks between offerings.
         */
        const val DELAY = 3

        /**
         * The chance of an offering not using up the bone.
         */
        const val SPARE_CHANCE = 0.5

        /**
         * How much more experience an offering gives than burying the bone.
         */
        const val EXP_MULTIPLIER = 3.5
    }

    /**
     * Whether the current offering leaves the bone in the inventory.
     */
    private var spared = false

    // A spared offering removes nothing, so the bone has to be checked for here.
    override fun executeIf(start: Boolean): Boolean =
        mob.state == EntityState.ACTIVE && mob.health > 0 && bone.id in mob.inventory

    override fun remove(): List<Item> {
        spared = rollSpared()
        return if (spared) emptyList() else listOf(bone.boneItem)
    }

    override fun execute() {
        if (!spared && mob.isRealBot()) BotProductionMetrics.recordSink(bone.id)
        mob.animation(Animations.PRAY)
        mob.playSound(Sound.POH_OFFER_BONES)
        mob.prayer.addExperience(bone.exp * EXP_MULTIPLIER)
        mob.sendMessage(if (spared) "The Dark Lord spares your sacrifice but still rewards you for your efforts."
                        else "The gods are very pleased with your offerings.")
        RandomEvents.offerActivity(mob, RandomEvents.Activity.PRAYER)
    }
}
