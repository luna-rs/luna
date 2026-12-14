package engine.combat.prayer

import api.predef.*

/**
 * The prayer orb's left click: quick prayers on or off.
 */
button(QuickPrayers.TOGGLE_BUTTON) { QuickPrayers.toggle(plr) }

/**
 * The prayer orb's "Setup" and "Finish setup" options.
 */
button(QuickPrayers.SETUP_BUTTON) { QuickPrayers.startSetup(plr) }

button(QuickPrayers.FINISH_SETUP_BUTTON) { QuickPrayers.finishSetup(plr) }
