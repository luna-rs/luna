package io.luna.net.client;

import io.luna.game.model.def.WeaponSpecialBarDefinition;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex;

/**
 * Authorizes the buttons that the fork's client draws itself. Most of them are virtual: the cache has no widget with
 * their id, so {@link ClientInterfaceState#allowsButton(int)} knows none of them. Each is allowed only while the client
 * shows it.
 * <p>
 * The ids are the constants of {@code Banking}, {@code QuickPrayers}, {@code ItemsKeptOnDeath} and {@code PriceChecker}.
 * {@code DrawnClientControlsTest} fails when one of those is missing here.
 *
 * @author cbartram
 */
final class DrawnClientControls {

    /**
     * The bank interface.
     */
    private static final int BANK = 5292;

    /**
     * The equipment tab's interface.
     */
    private static final int EQUIPMENT_TAB = 1644;

    /**
     * The emotes tab's buttons that switch running off and on, which the run orb clicks.
     */
    private static final int RUN_OFF = 152, RUN_ON = 153;

    private DrawnClientControls() {

    }

    /**
     * Returns whether the client shows the drawn button {@code id} to {@code player}.
     */
    static boolean allowsButton(Player player, int id, ClientInterfaceState state) {
        // The client sends this one by itself after every login, to say that it draws bank tabs.
        if (id == 20049) return true;
        if (state.isFullscreen()) return false;

        // The bank's amounts, quantities, deposit buttons, tabs, placeholders and fillers.
        if (id >= 20010 && id <= 20017 || id == 20020 || id == 20021 || id >= 20031 && id <= 20047) {
            return state.getMain() == BANK;
        }

        // The equipment tab's "items kept on death" and "guide prices".
        if (id == 20050 || id == 20051) {
            return !state.coversTabs() && state.getTab(TabIndex.EQUIPMENT) == EQUIPMENT_TAB;
        }
        return allowsOrb(player, id, state);
    }

    /**
     * The orbs beside the minimap stay in view while an interface such as the bank covers the side tabs.
     */
    private static boolean allowsOrb(Player player, int id, ClientInterfaceState state) {
        if (id >= 20001 && id <= 20003) return true;
        if (id == RUN_OFF || id == RUN_ON) return state.contains(state.getTab(TabIndex.EMOTE), id);

        // The special attack orb clicks the special bar of the weapon's combat tab.
        int tab = state.getTab(TabIndex.COMBAT);
        if (!state.contains(tab, id)) return false;
        WeaponSpecialBarDefinition special = player.getCombat().getWeapon().getTypeDef().getSpecial();
        return special != null && state.contains(special.getBar(), id);
    }
}
