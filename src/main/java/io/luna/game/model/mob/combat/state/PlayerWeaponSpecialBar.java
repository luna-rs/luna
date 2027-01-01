package io.luna.game.model.mob.combat.state;

import api.combat.specialAttack.SpecialActivationAction;
import api.combat.specialAttack.SpecialAttackHandler;
import api.combat.specialAttack.dsl.SpecialAttackDataReceiver;
import io.luna.Luna;
import io.luna.game.action.Action;
import io.luna.game.action.ActionType;
import io.luna.game.model.EntityState;
import io.luna.game.model.def.WeaponSpecialBarDefinition;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.varp.Varp;
import io.luna.game.task.Task;
import io.luna.net.msg.out.WidgetPositionMessageWriter;

/**
 * Handles special attack energy state and special attack bar updates for a player.
 * <p>
 * This class is responsible for toggling special attack activation, draining and restoring
 * special attack energy, and synchronizing the client-side special attack meter widget.
 *
 * @author lare96
 */
public final class PlayerWeaponSpecialBar {

    /**
     * The total number of segments in the special attack meter.
     */
    private static final int SPECIAL_BAR_SEGMENTS = 10;

    /**
     * The widget position used for a filled special attack segment.
     */
    private static final int SPECIAL_BAR_FILLED = 500;

    /**
     * The widget position used for an empty special attack segment.
     */
    private static final int SPECIAL_BAR_EMPTY = 0;

    /**
     * An {@link Action} that periodically restores special attack energy until it reaches full.
     */
    private final class SpecialBarRestorationAction extends Action<Player> {

        /**
         * Creates a new {@link SpecialBarRestorationAction}.
         */
        public SpecialBarRestorationAction() {
            super(player, ActionType.SOFT, false, Luna.settings().game().betaMode() ? 10 : 50);
        }

        @Override
        public boolean run() {
            restore(Luna.settings().game().betaMode() ? 100 : 10);
            return energy >= 100;
        }
    }

    /**
     * The player this special attack bar belongs to.
     */
    private final Player player;

    /**
     * The combat context owning this special attack bar.
     */
    private final PlayerCombatContext combat;

    /**
     * The current special attack energy, from {@code 0} to {@code 100}.
     */
    private int energy = 100;

    /**
     * {@code true} if special attack mode is currently enabled.
     */
    private boolean activated;

    private SpecialAttackDataReceiver selection;
    private SpecialActivationAction activation;
    private int prepaidHits;
    private Task queuedHit;

    /**
     * Held by the rune thrown axe while rebounds are in flight.
     */
    private boolean reboundLocked;

    /**
     * Creates a new {@link PlayerWeaponSpecialBar}.
     *
     * @param player the player this special bar belongs to.
     * @param combat the owning combat context.
     */
    public PlayerWeaponSpecialBar(Player player, PlayerCombatContext combat) {
        this.player = player;
        this.combat = combat;
    }

    /**
     * Toggles the current special attack activation state.
     */
    public void toggle() {
        // Before the first targeted maul hit launches, a second click buys the queued hit.
        if (activated && prepaidHits == 1 && !isLocked() && combat.getTarget() != null && matchesWeapon()) {
            int cost = selection.getDrain();
            if (checkEnergy(cost)) {
                prepayHit(cost);
            }
        } else if (activated) {
            toggleOff();
        } else {
            toggleOn();
        }
    }

    /**
     * Enables special attack mode.
     *
     * @return {@code true} if the special attack mode changed state.
     */
    public boolean toggleOn() {
        if (activated || isLocked()) {
            return false;
        }
        SpecialAttackDataReceiver receiver = SpecialAttackHandler.INSTANCE.find(combat.getWeapon().getSpecialAttackType());
        if (receiver == null || !checkEnergy(receiver.getDrain())) {
            return false;
        }
        if (receiver.getActivationOnly()) {
            SpecialActivationAction action = new SpecialActivationAction(player, receiver);
            if (!player.getActions().submitIfAbsent(action)) {
                return false;
            }
            activation = action;
        } else if (receiver.getInstant() && combat.getTarget() != null && !prepayHit(receiver.getDrain())) {
            return false;
        }
        selection = receiver;
        activated = true;
        player.sendVarp(new Varp(301, 1));
        return true;
    }

    /**
     * The first targeted maul hit is ready immediately. The second becomes ready before the next
     * combat loop, even when the first is still waiting for reach.
     */
    private boolean prepayHit(int cost) {
        if (prepaidHits >= 2 || !drain(cost, false)) {
            return false;
        }
        if (prepaidHits == 0) {
            prepaidHits++;
            return true;
        }
        queuedHit = new Task(1) {
            @Override
            protected void execute() {
                if (queuedHit != this) {
                    return;
                }
                if (player.getState() == EntityState.ACTIVE && matchesWeapon()) {
                    prepaidHits++;
                    cancel();
                } else {
                    forceOff();
                }
            }

            @Override
            protected void onCancel() {
                if (queuedHit == this) {
                    queuedHit = null;
                }
            }
        };
        player.getWorld().schedule(queuedHit);
        return true;
    }

    /**
     * Disables special attack mode.
     *
     * @return {@code true} if the special attack mode changed state.
     */
    public boolean toggleOff() {
        if (activated && !isLocked()) {
            // Switching off between maul clicks keeps the paid hit.
            deselect();
            return true;
        }
        return false;
    }

    /**
     * Verifies that the player has at least the specified amount of special attack energy available.
     * <p>
     * If the player's current energy is below the required amount, a warning message is sent and the special
     * attack bar is forcibly toggled off.
     *
     * @param amount The amount of special attack energy required.
     * @return {@code true} if the player has enough energy, otherwise {@code false}.
     */
    public boolean checkEnergy(int amount) {
        if (energy < amount) {
            // We don't have enough energy.
            player.sendMessage("You do not have enough special energy left.");
            deselect();
            return false;
        }
        return true;
    }

    /**
     * Updates the visual special attack meter for the currently equipped weapon.
     *
     * @return {@code true} if a special attack bar was present and updated.
     */
    public boolean update() {
        WeaponSpecialBarDefinition specialDef = combat.getWeapon().getTypeDef().getSpecial();
        if (specialDef == null) {
            return false;
        }

        int segment = SPECIAL_BAR_SEGMENTS;
        int segmentId = specialDef.getMeter();
        int fillSegments = energy / SPECIAL_BAR_SEGMENTS;

        int[] segments = specialDef.getSegments();
        if (segments != null) {
            for (int i = 0; i < segments.length; i++) {
                player.queue(new WidgetPositionMessageWriter(segments[i], fillSegments >= i + 1 ?
                        SPECIAL_BAR_FILLED : SPECIAL_BAR_EMPTY, 0));
            }
            return true;
        }
        for (int i = 0; i < SPECIAL_BAR_SEGMENTS; i++) {
            player.queue(new WidgetPositionMessageWriter(--segmentId, fillSegments >= segment ?
                    SPECIAL_BAR_FILLED : SPECIAL_BAR_EMPTY, 0));
            segment--;
        }
        return true;
    }

    /**
     * Drains special attack energy if enough energy is available.
     *
     * @param amount the amount of special energy to drain.
     * @param toggleOff {@code true} to disable special attack mode after draining.
     * @return {@code true} if the drain succeeded.
     */
    public boolean drain(int amount, boolean toggleOff) {
        if (energy >= amount) {
            energy -= amount;
            update();
            if (toggleOff) {
                toggleOff();
            }
            startRestoration();
            return true;
        }
        return false;
    }

    /**
     * Restores special attack energy, clamping the value to the maximum of {@code 100}.
     *
     * @param amount the amount of special energy to restore.
     */
    public void restore(int amount) {
        energy += amount;
        if (energy > 100) {
            energy = 100;
        }
        update();
    }

    /**
     * Starts periodic special attack energy restoration if the bar is not already full and no
     * restoration action is currently active.
     */
    public void startRestoration() {
        if (energy < 100) {
            player.getActions().submitIfAbsent(new SpecialBarRestorationAction());
        }
    }

    /**
     * Returns the current special attack energy.
     *
     * @return the special attack energy, from {@code 0} to {@code 100}.
     */
    public int getEnergy() {
        return energy;
    }

    /**
     * Sets the current special attack energy, clamping the value to the range {@code 0..100}. <strong>This only changes
     * the internal value. The bar still needs to be visually updated using {@link #update()}.</strong>
     *
     * @param specialEnergy The special attack energy to set.
     */
    public void setEnergy(int specialEnergy) {
        if (specialEnergy > 100) {
            specialEnergy = 100;
        } else if (specialEnergy < 0) {
            specialEnergy = 0;
        }
        energy = specialEnergy;
    }

    /**
     * Forcibly toggles special attack button off for the player.
     */
    public void forceOff() {
        if (selection != null) {
            combat.setFirstAttack(null);
        }
        if (activation != null) {
            activation.interrupt();
            return;
        }
        if (queuedHit != null) {
            queuedHit.cancel();
        }
        prepaidHits = 0;
        deselect();
    }

    private void deselect() {
        if (activated) {
            player.sendVarp(new Varp(301, 0));
            activated = false;
        }
        if (!isForced() && queuedHit == null) {
            selection = null;
        }
    }

    /**
     * Releases only the action that owns the delayed activation.
     */
    public boolean finishActivation(SpecialActivationAction action) {
        if (activation != action) {
            return false;
        }
        activation = null;
        deselect();
        return true;
    }

    /**
     * Consumes one instant hit on launch, charging only a selection armed without a target.
     */
    public void launchInstant(int cost) {
        if (isForced()) {
            prepaidHits--;
        } else {
            drain(cost, false);
        }
        deselect();
    }

    /**
     * Validates the selection before reusing or preparing an attack.
     */
    public SpecialAttackDataReceiver getCombatSpecial() {
        if (selection == null) {
            return null;
        }
        if (!matchesWeapon()) {
            forceOff();
            return null;
        }
        return selection.getActivationOnly() || (!activated && !isForced()) ? null : selection;
    }

    private boolean matchesWeapon() {
        return selection != null && selection == SpecialAttackHandler.INSTANCE.find(combat.getWeapon().getSpecialAttackType());
    }

    public boolean isActivated() {
        return activated;
    }

    public boolean isForced() {
        return prepaidHits > 0;
    }

    /**
     * @return If this special bar is locked and can't be toggled.
     */
    public boolean isLocked() {
        return reboundLocked || activation != null || queuedHit != null;
    }

    /**
     * Sets if this special bar is locked and can't be toggled.
     *
     * @param locked If this special bar is locked and can't be toggled.
     */
    public void setLocked(boolean locked) {
        reboundLocked = locked;
    }

    /**
     * @return The player this special attack bar belongs to.
     */
    public Player getPlayer() {
        return player;
    }
}
