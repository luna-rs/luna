package game.content.christmasCrisis

import engine.widget.settings.Emote
import io.luna.LunaContext
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.movement.wandering.DumbWanderingAction
import io.luna.game.model.mob.movement.wandering.WanderingFrequency

/**
 * Santa roams Varrock square and reacts to the outcome of the viewer's Christmas Crisis.
 *
 * @author lare96
 */
internal class ChristmasSanta(context: LunaContext) : Npc(context, ID, SPAWN) {
    companion object {
        const val ID = 1552
        private val SPAWN = Position(3214, 3424)
        private val WANDER_AREA = Area.of(3211, 3421, 3217, 3425, 0)

        private val CRY = Animation(Emote.CRY.id)
        private val JUMP_FOR_JOY = Animation(Emote.JOY_JUMP.id)
        private val ANGRY = Animation(Emote.ANGRY.id)
    }

    fun startRoaming() {
        submitAction(DumbWanderingAction(this, WANDER_AREA, WanderingFrequency.NORMAL))
    }

    fun playIdleEmote() {
        if (!walking.isEmpty || interactingWith != null || isLocked) return
        lock(5)
        animation(CRY)
    }

    override fun hasViewerSpecificAnimations(): Boolean = true

    override fun getAnimationFor(viewer: Player): Animation? {
        val animation = super.getAnimationFor(viewer)
        if (animation?.id != CRY.id) return animation
        return when (ChristmasCrisis.stage(viewer)) {
            ChristmasCrisis.Stage.SIDED_WITH_SANTA -> JUMP_FOR_JOY
            ChristmasCrisis.Stage.SIDED_WITH_ANTI_SANTA -> ANGRY
            else -> CRY
        }
    }
}
