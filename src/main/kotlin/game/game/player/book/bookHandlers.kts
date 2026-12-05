package game.player.book

import api.predef.*

button(BookInterface.PREVIOUS) { plr.overlays.getOverlay(BookInterface::class.java)?.turn(plr, -1) }
button(BookInterface.NEXT) { plr.overlays.getOverlay(BookInterface::class.java)?.turn(plr, 1) }
button(BookInterface.CLOSE) {
    if (plr.overlays.getOverlay(BookInterface::class.java) != null) plr.overlays.closeWindows()
}
