package engine.combat.prayer

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import game.player.Sound
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.varp.Varp
import io.luna.net.msg.out.VarpMessageWriter

/**
 * Quick prayers: a saved set of prayers that the prayer orb beside the minimap turns on and off in one click.
 *
 * The client sends virtual buttons that no cache interface uses. [TOGGLE_BUTTON] turns every prayer off when any is
 * on, and the saved set on otherwise. [SETUP_BUTTON] starts setup and [FINISH_SETUP_BUTTON] ends it; both may be sent
 * again in the state they lead to, so a click the server ignored (a controller can drop button clicks) cannot leave the
 * client's idea of setup reversed. During setup the prayer tab shows the saved set and a prayer click adds or removes
 * it instead of activating it. Changes to the active prayers are then kept in [Player.getCachedVarps] only, so leaving
 * setup or reconnecting shows the real ones.
 *
 * @author cbartram
 */
object QuickPrayers {

    /**
     * The virtual button that turns the quick prayers on or off.
     */
    const val TOGGLE_BUTTON = 20001

    /**
     * The virtual button that starts quick prayer setup.
     */
    const val SETUP_BUTTON = 20002

    /**
     * The virtual button that finishes quick prayer setup.
     */
    const val FINISH_SETUP_BUTTON = 20003

    /**
     * The varp of the first prayer. Each prayer's bit in the saved set is its varp's distance from this one, which the
     * cache fixes, so the saved sets survive changes to the order of [CombatPrayer].
     */
    private const val FIRST_PRAYER_VARP = 83

    /**
     * The saved set, one bit per prayer, see [FIRST_PRAYER_VARP].
     */
    private var Player.quickPrayerMask by Attr.int().persist("quick_prayers")

    /**
     * True while the prayer tab shows the saved set for setup.
     */
    private var Player.quickPrayerSetup by Attr.boolean()

    /**
     * Returns the saved quick prayers of [player], in [CombatPrayer] order.
     */
    fun selected(player: Player): List<CombatPrayer> {
        val mask = player.quickPrayerMask
        return CombatPrayer.VALUES.filter { mask and bit(it) != 0 }
    }

    /**
     * Returns `true` while [player] is choosing quick prayers.
     */
    @JvmStatic
    fun inSetup(player: Player): Boolean = player.quickPrayerSetup

    /**
     * Turns every active prayer off if any is on, otherwise activates each saved quick prayer with the same checks a
     * prayer click has. A press during setup finishes setup first.
     */
    fun toggle(player: Player) {
        if (inSetup(player)) {
            finishSetup(player)
        }
        val prayers = player.combat.prayers
        if (prayers.active.isNotEmpty()) {
            prayers.deactivateAll()
            player.playSound(Sound.CANCEL_PRAYER)
            return
        }
        val selected = selected(player)
        if (selected.isEmpty()) {
            player.sendMessage("You haven't selected any quick prayers.")
            return
        }
        for (prayer in selected) {
            prayers.activate(prayer)
            if (player.prayer.level == 0) {
                // Out of points: the first activation already said so.
                break
            }
        }
    }

    /**
     * Starts setup, showing the saved set on the prayer tab. During setup it shows the set again.
     */
    fun startSetup(player: Player) {
        player.quickPrayerSetup = true
        player.tabs.show(TabIndex.PRAYER)
        showSelection(player)
    }

    /**
     * Leaves setup and shows the active prayers again. Outside setup it shows them again.
     */
    fun finishSetup(player: Player) {
        player.quickPrayerSetup = false
        val active = player.combat.prayers.active
        for (prayer in CombatPrayer.VALUES) {
            player.sendVarp(Varp(prayer.varp, if (prayer in active) 1 else 0))
        }
    }

    /**
     * Adds [prayer] to the saved set, replacing any saved prayer of its [CombatPrayer.group], or removes it when it is
     * already saved. The whole set is sent again afterwards, since the client flips a clicked prayer on its own.
     */
    fun select(player: Player, prayer: CombatPrayer) {
        var mask = player.quickPrayerMask
        if (mask and bit(prayer) != 0) {
            mask = mask and bit(prayer).inv()
        } else if (player.prayer.staticLevel < prayer.level) {
            player.sendMessage("Your Prayer level is not high enough to use this.")
        } else {
            prayer.group?.getPrayers()?.forEach { mask = mask and bit(it).inv() }
            mask = mask or bit(prayer)
        }
        player.quickPrayerMask = mask
        showSelection(player)
    }

    /**
     * Leaves setup without sending anything, for a client that is shown the real prayer varps another way.
     */
    @JvmStatic
    fun clearSetup(player: Player) {
        player.quickPrayerSetup = false
    }

    /**
     * Sends a prayer varp for an active prayer change. During setup the client keeps showing the saved set, so the
     * value is only remembered for when setup ends.
     */
    fun sendActiveVarp(player: Player, prayer: CombatPrayer, value: Int) {
        if (inSetup(player)) {
            player.cachedVarps[prayer.varp] = value
        } else {
            player.sendVarp(Varp(prayer.varp, value))
        }
    }

    /**
     * Shows the saved set on the prayer tab without recording it as the prayer varps, which stay the active prayers.
     */
    private fun showSelection(player: Player) {
        val mask = player.quickPrayerMask
        for (prayer in CombatPrayer.VALUES) {
            player.queue(VarpMessageWriter(Varp(prayer.varp, if (mask and bit(prayer) != 0) 1 else 0)))
        }
    }

    private fun bit(prayer: CombatPrayer) = 1 shl (prayer.varp - FIRST_PRAYER_VARP)
}
