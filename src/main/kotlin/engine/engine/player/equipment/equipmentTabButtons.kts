package engine.player.equipment

import api.predef.*
import io.luna.Luna

/**
 * The equipment tab's "View items kept on death" and "View guide prices" buttons, which the client draws over the tab
 * and sends as virtual buttons. `::kept` in `playerToolsCmd.kts` opens the first screen for clients without them.
 */
button(ItemsKeptOnDeath.BUTTON) { plr.overlays.open(ItemsKeptOnDeath.journal(plr, Luna.settings().game().betaMode())) }

button(PriceChecker.BUTTON) { plr.overlays.open(PriceChecker.journal(plr)) }
