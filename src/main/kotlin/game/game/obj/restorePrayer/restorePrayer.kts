package game.obj.restorePrayer

import api.predef.*
import api.predef.ext.*
import game.player.Animations
import game.player.Sound
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.mob.Player

/**
 * Restores the player's prayer points.
 */
fun restore(plr: Player) {
    val prayer = plr.prayer
    if (prayer.level < prayer.staticLevel) {
        prayer.level = prayer.staticLevel
        plr.animation(Animations.PRAY)
        plr.playSound(Sound.PRAYER_RECHARGE)
        plr.sendMessage("You recharge your prayer points.")
    } else {
        plr.sendMessage("You already have full prayer points.")
    }
}

/* Match all altar objects.  */
on(ServerLaunchEvent::class) {
    for (def in GameObjectDefinition.ALL) {
        if (def == null) continue
        if (def.id() == 6552 || def.id() == 412 || def.id() == 3521) {
            // Ancient altar, the Yanille Agility Dungeon's trapped altar, and the Altar of Nature's own boost.
            continue
        }
        if (def.actions.contains("Pray-at") && (def.id() == 4859 || def.name!!.contains("altar", true))) {
            object1(def.id()) { restore(plr) }
        }
    }
}
