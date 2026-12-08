package engine.trade

import api.attr.Attr
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player

private val tradingWithAttribute = Attr.int { -1 }

/**
 * The current trading partner.
 */
var Player.tradingWith by tradingWithAttribute

/**
 * Checks whether this participant can start a native trade when the interaction reaches its target.
 */
fun Player.canStartTrade(): Boolean =
    state == EntityState.ACTIVE && isAlive && !combat.inCombat() && !overlays.hasWindow()

/**
 * Clears any unanswered request and uses the native close path to refund an open trade to both participants.
 */
fun Player.cancelTrade() {
    if (attributes().has(tradingWithAttribute.attr)) tradingWith = -1
    if (overlays.has(OfferTradeInterface::class.java) || overlays.has(ConfirmTradeInterface::class.java)) {
        overlays.closeWindows()
    }
}
