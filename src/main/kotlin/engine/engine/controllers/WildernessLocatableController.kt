package engine.controllers

import api.bot.isRealBot
import api.bot.social.BotWildernessLures

import api.attr.Attr
import api.predef.*
import com.google.common.collect.ImmutableSet
import engine.combat.status.StatusEffectType
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionalTrigger
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.controller.PlayerAreaListener
import io.luna.game.model.mob.overlay.WalkableInterface

/**
 * A [PlayerAreaListener] that manages wilderness-specific state while a player is inside the wilderness.
 *
 * @author lare96
 */
object WildernessLocatableController : PlayerAreaListener() {

    /**
     * The player's current wilderness level.
     *
     * This value should be {@code 0} whenever the player is outside the wilderness.
     */
    var Player.wildernessLevel by Attr.int()

    /**
     * Computes the wilderness level at a position. The dungeons sit 6400 tiles north of the surface, so they share its
     * levels.
     *
     * @param position The position.
     * @return The wilderness level, or `0` outside the wilderness.
     */
    fun levelAt(position: Position): Int {
        if (!inside(position)) {
            return 0
        }
        val y = if (position.y > 6400) position.y - 6400 else position.y
        return ((y - 3520) / 8) + 1
    }

    override fun enter(plr: Player) {
        plr.overlays.open(WalkableInterface(197))
        plr.contextMenu.show(OPTION_ATTACK)
        plr.controllers.register(WildernessController(plr))
        if(plr.isRealBot()) {
            // Less confident = more scared when in the wilderness.
            plr.emotions.add(EmotionalTrigger(EmotionType.SCARED, 0.25 * (1.0 - plr.personality.confidence)))
        }
    }

    override fun exit(plr: Player) {
        BotWildernessLures.onWildernessExit(plr)
        plr.contextMenu.hide(OPTION_ATTACK)
        plr.overlays.closeWalkable()
        plr.wildernessLevel = 0
        plr.status.remove(StatusEffectType.TELEBLOCK)
        plr.controllers.unregister()
    }

    override fun computeLocatables(): ImmutableSet<Locatable> = ImmutableSet.of(
        Area.of(2944, 3519, 3392, 3966),
        // The Wilderness dungeons, which sit 6400 tiles north of the surface.
        Area.of(2944, 9920, 3391, 12799)
    )
}
