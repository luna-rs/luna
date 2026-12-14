package engine.combat.prayer

import api.predef.*

// Dynamically add listeners for all prayers. During quick prayer setup a click chooses the prayer instead.
for (prayer in CombatPrayer.VALUES) {
    button(prayer.button) {
        if (QuickPrayers.inSetup(plr)) {
            QuickPrayers.select(plr, prayer)
        } else {
            plr.combat.prayers.activate(prayer)
        }
    }
}
