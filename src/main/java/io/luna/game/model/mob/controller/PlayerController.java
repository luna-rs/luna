package io.luna.game.model.mob.controller;

import game.skill.magic.teleportSpells.TeleportAction;
import io.luna.game.LogoutService;
import io.luna.game.action.impl.LockedAction;
import io.luna.game.event.impl.ControllableEvent;
import io.luna.game.model.Position;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Player;

/**
 * A base controller that can intercept and regulate core {@link Player} behaviour.
 * <p>
 * Controllers act as lifecycle hooks that allow systems such as the Wilderness, minigames, dungeons, or special
 * regions to modify or restrict player actions. Only one controller may be active at a time, and it is evaluated
 * before actions such as movement, teleporting, combat, logout, or event execution occur.
 * <p>
 * Implementations override specific methods to selectively block or alter player behaviour while the controller is
 * registered.
 *
 * @author lare96
 */
public class PlayerController {

    /**
     * The player this controller is attached to.
     */
    private final Player player;

    /**
     * Creates a new {@link PlayerController}.
     *
     * @param player The player this controller controls.
     */
    public PlayerController(Player player) {
        this.player = player;
    }

    /**
     * Called when this controller is registered to the player.
     * <p>
     * Override to initialize controller-specific state, interfaces, or flags.
     */
    public void register() {

    }

    /**
     * Called when this controller is unregistered from the player.
     * <p>
     * Override to clean up any controller-specific state or UI changes.
     */
    public void unregister() {

    }

    /**
     * Called once every game tick (~600ms) before the player update cycle.
     * <p>
     * Override to apply periodic logic.
     */
    public void process() {

    }

    /**
     * Called whenever the player changes position.
     * <p>
     * Useful for region-based logic such as updating wilderness level, triggering area transitions, or enforcing
     * boundary restrictions.
     */
    public void move() {

    }

    /**
     * Returns whether this controller observes the world without participating in collision, combat, or area events.
     *
     * @return {@code true} for a spectator controller, otherwise {@code false}.
     */
    public boolean isSpectator() {
        return false;
    }

    /**
     * Prepares this player for a final logout, including forced disconnects and logout timeouts.
     */
    public void beforeLogout() {

    }

    /**
     * Returns the position to persist while this controller is active.
     *
     * @return An active traversal's safe saved position, or the player's ordinary world position.
     */
    public Position getPersistencePosition() {
        LockedAction traversal = player.getActions().first(LockedAction.class);
        return traversal == null ? player.getPosition() : traversal.getPersistencePosition();
    }

    /**
     * Called when {@link LogoutService} attempts to finalize logout.
     * <p>
     * This applies to all logout sources, including manual logout, disconnects, and forced logout conditions.
     *
     * @return {@code false} to prevent logout, otherwise {@code true}.
     */
    public boolean logout() {
        return true;
    }

    /**
     * @return Whether recent combat prevents an ordinary logout in this activity.
     */
    public boolean isCombatLogoutBlocked() {
        return player.getCombat().isLogoutBlocked();
    }

    /**
     * @return Whether this activity should run during the reconnect window after a lost connection.
     */
    public boolean retainOnDisconnect() {
        return false;
    }

    /**
     * Called when a {@link TeleportAction} attempts to move the player.
     * <p>
     * Controllers may block teleports in restricted areas such as the Wilderness or minigames.
     *
     * @param action The teleport action being attempted.
     * @return {@code true} if teleporting is allowed, otherwise {@code false}.
     */
    public boolean teleport(TeleportAction action) {
        return true;
    }

    /**
     * Called when the player attempts to enter combat with another {@link Mob}.
     * <p>
     * By default, this validates standard combat eligibility by determining if the victim is a {@link Player}.
     * <p>
     * Controllers may override this to enforce region-specific combat rules such as wilderness level checks,
     * safe zones, or minigame combat restrictions.
     *
     * @param victim The target mob the player is attempting to attack.
     * @return {@code true} if combat may proceed, otherwise {@code false}.
     */
    public boolean combat(Mob victim) {
        if (victim instanceof Player) {
            player.sendMessage("You cannot attack players here.");
            return false;
        }
        return true;
    }

    /**
     * Receives a committed player attack, including a secondary target, before its damage is delivered.
     * Misses and zero-damage attacks count; target selection, pursuit, and rejected attacks do not. Controllers
     * can apply aggression rules here without adding side effects to repeated combat-permission checks.
     *
     * @param victim The player receiving the committed attack.
     */
    public void pvpAttackCommitted(Player victim) {
    }

    /**
     * Checks whether a dying player may damage this target with Retribution. Ordinary area/team restrictions still
     * apply; controllers whose combat checks require a living attacker may override this death-specific permission.
     *
     * @param victim The potential recipient of Retribution damage.
     * @return Whether the current area or activity permits this damage.
     */
    public boolean retribution(Mob victim) {
        return combat(victim);
    }

    /**
     * Retains a surviving fired projectile for an activity instead of placing it on the ground.
     *
     * @param item The single consumed item that survived its breakage roll.
     * @return Whether this controller accepted responsibility for returning the item to its owner.
     */
    public boolean recoverAmmo(io.luna.game.model.item.Item item) {
        return false;
    }

    /**
     * Called before a generated {@link ControllableEvent} is processed or posted
     * to plugins.
     * <p>
     * Controllers may terminate or transform events before they execute. This is
     * useful for restricting commands, blocking interactions, or enforcing area
     * behaviour rules.
     * <p>
     * Example usage:
     *
     * <pre>{@code
     * @Override
     * public boolean event(ControllableEvent event) {
     *     if(event instanceof CommandEvent) {
     *         String cmdName = ((CommandEvent) event).getName();
     *         if(!cmdName.equals("getscore")) {
     *             player.sendMessage("Only the ::getscore command can be used here!");
     *             return false;
     *         }
     *     }
     *     return true;
     * }
     * }</pre>
     *
     * @param event The event that may be transformed or cancelled.
     * @return {@code false} to terminate the event, otherwise {@code true}.
     */
    public boolean event(ControllableEvent event) {
        return true;
    }

    /**
     * Returns the player this controller was constructed for.
     *
     * @return The controller owner.
     */
    public final Player getPlayer() {
        return player;
    }

}
