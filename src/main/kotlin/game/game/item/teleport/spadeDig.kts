package game.item.teleport

import api.predef.*
import api.predef.ext.*
import game.content.piratesTreasure.PiratesTreasure
import game.content.treasureTrails.TreasureTrails
import game.skill.firemaking.lightSource.LightSource
import game.content.barrows.BarrowsBrother
import game.content.barrows.BarrowsRun
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation

/**
 * The spade item id.
 */
val SPADE = 952

/**
 * The dig animation, played on every dig.
 */
val SPADE_DIG_ANIMATION = Animation(830)

/**
 * The ticks between digging through and landing below, which lets the dig animation finish first.
 */
val SPADE_FALL_DELAY = 2

/**
 * Digs with the spade, falling through [spot] once the dig animation has played, or finding nothing if [spot] is
 * `null`.
 */
fun Player.digWithSpade(spot: SpadeDigSpot?) {
    walking.clear()
    animation(SPADE_DIG_ANIMATION)
    if (TreasureTrails.dig(this)) return
    if (PiratesTreasure.dig(this)) return
    if (game.content.fenkenstrain.CastleObjects.digNearby(this)) return
    if (spot == null) {
        sendMessage("Nothing interesting happens.")
        return
    }
    if (spot == SpadeDigSpot.FALADOR_MOLE_HILLS) {
        MoleEntrance.enter(this)
        return
    }
    if (spot.dark && LightSource.brightness(this) == 0) {
        sendMessage("It's going to be dark down there, I should bring a light source.")
        return
    }
    lock()
    world.scheduleOnce(SPADE_FALL_DELAY) {
        unlock()
        if (isAlive) {
            if (BarrowsBrother.entries.any { it.digSpot == spot }) {
                BarrowsRun.enterCrypt(this)
                sendMessage("You've broken into a crypt!")
            }
            move(spot.landing)
            spot.arrival?.let { sendMessage(it) }
        }
    }
}

// Every Dig goes through this one handler, because all listeners registered for the spade run.
item1(SPADE) {
    plr.digWithSpade(SpadeDigSpot.forPosition(plr.position))
}
