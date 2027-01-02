package io.luna.game.model.mob.combat.state;

import io.luna.game.model.mob.interact.InteractionPolicy;
import io.luna.game.model.mob.interact.InteractionType;

import api.combat.player.PlayerCombatHandler;
import api.combat.specialAttack.dsl.SpecialAttackBuilderReceiver;
import api.combat.specialAttack.dsl.SpecialAttackDataReceiver;
import engine.combat.prayer.CombatPrayerSet;
import io.luna.game.action.Action;
import io.luna.game.action.ActionType;
import io.luna.game.model.def.AmmoDefinition;
import io.luna.game.model.def.CombatSpellDefinition;
import io.luna.game.model.def.CombatStyleDefinition;
import io.luna.game.model.def.WeaponAnimationDefinition;
import io.luna.game.model.EntityState;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.item.Equipment.EquipmentBonus;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.PlayerContextMenuOption;
import io.luna.game.model.mob.Spellbook;
import io.luna.game.model.mob.combat.AmmoType;
import io.luna.game.model.mob.combat.CombatAction;
import io.luna.game.model.mob.combat.CombatFormula;
import io.luna.game.model.mob.combat.CombatFormula.PhysicalType;
import io.luna.game.model.mob.combat.CombatStance;
import io.luna.game.model.mob.combat.attack.CombatAttack;
import io.luna.game.model.mob.combat.attack.PlayerMagicCombatAttack;
import io.luna.game.model.mob.combat.attack.PlayerMeleeCombatAttack;
import io.luna.game.model.mob.combat.attack.PlayerRangedCombatAttack;
import io.luna.game.model.mob.combat.damage.CombatDamageAction;
import io.luna.game.model.mob.combat.damage.CombatDamageType;
import io.luna.game.model.mob.varp.PersistentVarp;

import java.util.function.BooleanSupplier;

import static io.luna.game.model.def.CombatSpellDefinition.NONE;

/**
 * A {@link CombatContext} implementation for {@link Player}s.
 * <p>
 * This class provides player-specific combat state and behavior, including prayer handling, weapon state, special
 * attacks, ranged ammunition state, magic state, and attack construction.
 * Each combat update rechecks target attackability and, for player targets, the attacker's PvP permission before
 * consulting active controllers.
 *
 * @author lare96
 */
public final class PlayerCombatContext extends CombatContext<Player> {

    /**
     * The owning player.
     */
    private final Player player;

    /**
     * The player's active combat prayer set.
     */
    private final CombatPrayerSet prayers;

    /**
     * Provides weapon-derived combat properties for the player.
     */
    private final PlayerCombatWeapon weapon;

    /**
     * Manages the player's special attack bar state and related behavior.
     */
    private final PlayerWeaponSpecialBar specialBar;

    /**
     * Tracks the player's ranged weapon and ammunition state.
     */
    private final PlayerRangedCombat ranged;

    /**
     * Tracks the player's magic combat state, including selected spells, autocast state, and Tele Block status.
     */
    private final PlayerMagicCombat magic;

    /**
     * A cached first attack supplied externally, usually by interaction code.
     * <p>
     * When present, this attack is consumed before normal attack selection logic in
     * {@link CombatContext#getNextAttack(Mob)}. A cached attack for a different victim is discarded and a new attack
     * is selected for the current target. Changes to the weapon, ammunition, style, spellbook, spell selection, or
     * special-attack selection also invalidate the cached attack.
     */
    private CombatAttack<Player> firstAttack;

    /**
     * Selection state captured when the first attack is cached, or {@code null} when no attack is cached.
     */
    private AttackSelection firstAttackSelection;

    /**
     * The interaction action owning an unconsumed prepared attack until it hands off to combat.
     */
    private Action<?> firstAttackOwner;

    /**
     * A temporary, target-specific movement lease owned by a bot combat script.
     */
    private Object pursuitOwner;
    private Mob pursuitTarget;
    private BooleanSupplier pursuitActive;
    private long pursuitLeaseTick;

    /**
     * Navigation and attack validation must agree on the one tick allowed for an opponent to walk off our tile.
     */
    private long separationTick = -1;

    /**
     * A staged PK switch, with the approach rules from before any item was changed.
     *
     * @author lare96
     */
    public record EquipmentSwitch(Player target, InteractionPolicy pursuitPolicy) {
    }

    private EquipmentSwitch equipmentSwitch;

    /**
     * The owner of an active withdrawal hold, kept separately from explicit combat disables.
     */
    private Object tacticalWithdrawal;

    /**
     * Suppresses outgoing combat while an active PK fight takes a short step back.
     * The returned owner can release this hold independently of other combat restrictions.
     *
     * @return The hold owner, or {@code null} if an existing restriction prevents withdrawal.
     */
    public Object beginTacticalWithdrawal() {
        if (isDisabled() || isEquipmentSwitching()) {
            return null;
        }
        tacticalWithdrawal = new Object();
        return tacticalWithdrawal;
    }

    /**
     * Releases the hold only for the withdrawal that acquired it.
     */
    public void finishTacticalWithdrawal(Object owner) {
        if (tacticalWithdrawal == owner) {
            tacticalWithdrawal = null;
        }
    }

    @Override
    public boolean isDisabled() {
        return tacticalWithdrawal != null || super.isDisabled();
    }

    /**
     * Defers outgoing attacks while a bot changes equipment through native clicks.
     */
    public EquipmentSwitch beginEquipmentSwitch(Player target, InteractionPolicy pursuitPolicy) {
        equipmentSwitch = new EquipmentSwitch(target, pursuitPolicy);
        return equipmentSwitch;
    }

    /**
     * Releases only the switch owned by the finishing coroutine.
     */
    public void finishEquipmentSwitch(EquipmentSwitch owner) {
        if (equipmentSwitch == owner) {
            equipmentSwitch = null;
        }
    }

    public EquipmentSwitch getEquipmentSwitch() {
        return equipmentSwitch;
    }

    public boolean isEquipmentSwitching() {
        return equipmentSwitch != null;
    }

    @Override
    public void retaliate(Mob enemy) {
        if (equipmentSwitch == null && !player.getWalking().isPlayerMoving()) {
            super.retaliate(enemy);
            if (getTarget() == enemy && player.getActions().first(CombatAction.class) != null) {
                // Fighting back takes over from whatever the player was doing, as a clicked attack does.
                for (Action<?> action : player.getActions().getAll(ActionType.WEAK)) {
                    if (!(action instanceof CombatAction)) {
                        action.interrupt();
                    }
                }
            }
        }
    }

    /**
     * Keeps ordinary combat pursuit from replacing a bot script's positioning movement.
     * The lease must be refreshed within twenty game ticks and never applies to human players or PvP.
     */
    public void holdPursuit(Object owner, Npc target, BooleanSupplier active) {
        if (!(player instanceof Bot controller && (controller.isBot() || controller.isAutomationActive()))) {
            return;
        }
        pursuitOwner = java.util.Objects.requireNonNull(owner);
        pursuitTarget = java.util.Objects.requireNonNull(target);
        pursuitActive = java.util.Objects.requireNonNull(active);
        pursuitLeaseTick = player.getWorld().getCurrentTick();
    }

    /**
     * Releases only the requesting script's movement lease, leaving a replacement owner untouched.
     */
    public void releasePursuit(Object owner) {
        if (pursuitOwner == owner) {
            pursuitOwner = null;
            pursuitTarget = null;
            pursuitActive = null;
        }
    }

    /**
     * Validates the lease against its exact live target and owning activity before suppressing a chase.
     */
    public boolean isPursuitHeld(Mob target) {
        if (pursuitOwner == null) {
            return false;
        }
        if (!(player instanceof Bot controller && (controller.isBot() || controller.isAutomationActive())) || target != pursuitTarget || player.getState() != EntityState.ACTIVE ||
                target.getState() != EntityState.ACTIVE || !player.isAlive() || !target.isAlive() ||
                player.getWorld().getCurrentTick() - pursuitLeaseTick > 20 || !pursuitActive.getAsBoolean()) {
            releasePursuit(pursuitOwner);
            return false;
        }
        return true;
    }

    /**
     * The attack-selection inputs that must remain unchanged before a prepared first attack can be reused.
     * Item identifiers are copied so replacing a weapon or ammunition invalidates the cache even for the same victim.
     *
     * @author lare96
     */
    private record AttackSelection(int weaponId, int ammunitionId, CombatStyleDefinition style,
                                   CombatSpellDefinition selectedSpell, CombatSpellDefinition autocastSpell,
                                   Spellbook spellbook, boolean autocasting, SpecialAttackDataReceiver special) {
    }

    /**
     * Captures the current equipment and casting inputs used when selecting the next attack.
     *
     * @return An immutable selection snapshot, without consuming runes, ammunition, or special energy.
     */
    private AttackSelection captureAttackSelection() {
        return new AttackSelection(player.getEquipment().computeIdForIndex(Equipment.WEAPON),
                player.getEquipment().computeIdForIndex(Equipment.AMMUNITION), weapon.getStyleDef(),
                magic.getSelectedSpell(), magic.getAutocastSpell(), player.getSpellbook(), magic.isAutocasting(),
                specialBar.getCombatSpecial());
    }

    /**
     * Creates a new {@link PlayerCombatContext}.
     *
     * @param player The owning player.
     */
    public PlayerCombatContext(Player player) {
        super(player);
        this.player = player;
        prayers = new CombatPrayerSet(player);
        weapon = new PlayerCombatWeapon(player);
        specialBar = new PlayerWeaponSpecialBar(player, this);
        ranged = new PlayerRangedCombat(player);
        magic = new PlayerMagicCombat(player);
    }

    /**
     * Allows a melee opponent with a valid queued step to separate the players before we step away.
     * If that step is cancelled, normal separation resumes on the next tick.
     */
    public boolean waitForOpponentStep(Player opponent, InteractionPolicy policy) {
        if (policy.getType() != InteractionType.SIZE || policy.getDistance() != 1 ||
                player.isBot() || opponent.isBot() || getTarget() != opponent ||
                !player.getPosition().equals(opponent.getPosition()) || player.getStatus().isImmobilized()) {
            return false;
        }
        long tick = player.getWorld().getCurrentTick();
        if (separationTick == tick) {
            return true;
        }
        if (separationTick >= 0 || !opponent.getWalking().hasTraversableStep()) {
            return false;
        }
        separationTick = tick;
        player.getWalking().clear();
        return true;
    }

    @Override
    public boolean onCombatProcess(boolean reached) {
        if (separationTick >= 0 && (getTarget() == null || !player.getPosition().equals(getTarget().getPosition()))) {
            separationTick = -1;
        }
        // Handle combat hooks and check controllers to make sure we can attack.
        PlayerCombatHandler.INSTANCE.consumeCombat(player);
        return canAttackCurrentTarget();
    }

    /**
     * Checks the current target's attackability and the player's combat permissions.
     * <p>
     * The post-movement combat retry uses this method without repeating script processing hooks or attack
     * selection. Player targets also require the attacker to remain eligible for player combat.
     *
     * @return {@code true} if the target and active controllers permit combat, otherwise {@code false}.
     */
    public boolean canAttackCurrentTarget() {
        Mob target = getTarget();
        return target != null && target.getCombat().isAttackable() &&
                (!(target instanceof Player) || isAttackable()) && player.getControllers().checkCombat(target);
    }

    @Override
    public int getDefaultMaxHit(CombatDamageType type) {
        if (type == CombatDamageType.MAGIC) {
            if (magic.getSelectedSpell() != NONE) {
                return magic.getMaxHit(magic.getSelectedSpell());
            } else if (magic.getAutocastSpell() != NONE) {
                return magic.getMaxHit(magic.getAutocastSpell());
            } else {
                throw new IllegalStateException("No selected or autocasted combat spell to get the max hit from.");
            }
        } else {
            return CombatFormula.calculatePhysicalMaxHit(player, type == CombatDamageType.RANGED ?
                    PhysicalType.RANGED : PhysicalType.MELEE);
        }
    }

    @Override
    public CombatAttack<Player> getNextAttack(Mob victim) {

        // Handle cached initial attack from interaction code.
        if (firstAttack != null) {
            CombatAttack<Player> nextAttack = firstAttack;
            boolean selectionUnchanged = captureAttackSelection().equals(firstAttackSelection);
            setFirstAttack(null);
            if (nextAttack.getVictim() == victim && selectionUnchanged) {
                return nextAttack;
            }
        }

        // Combat hooks from scripts always take first priority.
        CombatAttack<Player> hook = PlayerCombatHandler.INSTANCE.supplyAttack(player, victim);
        if (hook != null) {
            return hook;
        }

        // Handle a special attack if applicable.
        SpecialAttackDataReceiver receiver = specialBar.getCombatSpecial();
        if (receiver != null && !magic.isCasting()) {
            CombatAttack<Player> attack =
                    receiver.getAttackTransformer().invoke(new SpecialAttackBuilderReceiver(mob, victim, receiver));
            if (attack != null) {
                if (receiver.getInstant()) {
                    attack.setIgnoreAttackDelay(true);
                }
                return attack;
            }
        }
        return getDefaultAttack(victim);
    }

    @Override
    public boolean isAutoRetaliate() {
        return player.getVarpManager().getValue(PersistentVarp.AUTO_RETALIATE) == 0;
    }

    /**
     * Gets half the weapon's base attack interval for idle auto-retaliation.
     * <p>
     * Rapid ranged styles subtract their rapid tick after halving the base interval. Their configured attack
     * speed already contains that reduction, so it is restored before the division. The result may be zero.
     *
     * @return The non-negative retaliation delay in game ticks.
     */
    @Override
    protected int getRetaliationDelay() {
        int speed = getWeapon().getSpeed();
        return switch (getWeapon().getStyleDef().getType()) {
            // Style speeds already subtract the rapid tick; the flinch subtracts it after halving the base speed.
            case CROSSBOW_RAPID, SHORTBOW_RAPID, LONGBOW_RAPID, KNIFE_RAPID, THROWN_AXE_RAPID, DART_RAPID,
                 JAVELIN_RAPID ->
                    Math.max(0, (speed + 1) / 2 - 1);
            default -> Math.max(0, speed / 2);
        };
    }

    @Override
    public void onCombatFinished() {
        separationTick = -1;
        if (firstAttackOwner == null) {
            setFirstAttack(null);
        }
        releasePursuit(pursuitOwner);
    }

    @Override
    public void reset() {
        separationTick = -1;
        tacticalWithdrawal = null;
        equipmentSwitch = null;
        releasePursuit(pursuitOwner);
        setFirstAttack(null);
        super.reset();
    }

    @Override
    public EquipmentBonus getAttackStyleBonus() {
        return weapon.getStyleDef().getBonus();
    }

    @Override
    public void onNextDefence(Mob attacker, CombatDamageAction action) {
        PlayerCombatHandler.INSTANCE.consumeDefence(mob, attacker, action);
    }

    @Override
    public CombatAttack<Player> getDefaultAttack(Mob victim) {
        if (magic.isCasting()) {
            // Prepare a magic attack if we're auto-casting or have a spell selected.
            boolean selected = magic.getSelectedSpell() != NONE;
            CombatSpellDefinition castSpell = selected ? magic.getSelectedSpell() : magic.getAutocastSpell();
            return new PlayerMagicCombatAttack(player, victim, castSpell);
        } else if (weapon.isRanged()) {
            return new PlayerRangedCombatAttack(player, victim);
        } else {
            return new PlayerMeleeCombatAttack(player, victim, weapon.getStyleDef());
        }
    }

    @Override
    public boolean isAttackable() {
        return !player.getControllers().getPrimary().isSpectator() && player.isAlive() &&
                player.getContextMenu().contains(PlayerContextMenuOption.ATTACK);
    }

    @Override
    public int getAttackAnimation(CombatDamageType type) {
        if (type == CombatDamageType.RANGED && getAmmoDef().getType() == AmmoType.BOLT_RACK) {
            // Karils x-bow exception.
            return 2075;
        }
        int weaponId = player.getEquipment().computeIdForIndex(Equipment.WEAPON);
        if (weaponId > 0) {
            WeaponAnimationDefinition weaponAnimationDef = WeaponAnimationDefinition.ALL.get(weaponId);
            if (weaponAnimationDef != null) {
                int animation = weaponAnimationDef.getAttackAnimation(weapon.getStyleDef().getType());
                if(animation != -1) {
                    return animation;
                }
            }
        }
        // Otherwise, use the default attack animation from 'weapon_type_data.jsonc'.
        return weapon.getStyleDef().getAttackAnimation();
    }

    @Override
    public int getDefenceAnimation(CombatDamageType type, int damage) {
        int shieldId = player.getEquipment().computeIdForIndex(Equipment.SHIELD);
        if (shieldId > 0 && type != CombatDamageType.MAGIC) {
            // Block animation for non-magic based attacks when a shield is equipped.
            return 1156;
        }

        // 0 damage with no shield equipped results in no animation.
        if(damage == 0) {
            return -1;
        }

        int weaponId = player.getEquipment().computeIdForIndex(Equipment.WEAPON);
        if (weaponId > 0) {
            WeaponAnimationDefinition weaponAnimationDef = WeaponAnimationDefinition.ALL.get(weaponId);
            if (weaponAnimationDef != null) {
                int animation = weaponAnimationDef.getDefenceAnimation(weapon.getStyleDef().getType());
                if (animation != -1) {
                    return animation;
                }
            }
        }
        // Otherwise, use the default defence animation from 'weapon_type_data.jsonc'.
        return weapon.getStyleDef().getDefenceAnimation();
    }

    /**
     * @return The combat prayer set.
     */
    public CombatPrayerSet getPrayers() {
        return prayers;
    }

    /**
     * @return The combat weapon helper.
     */
    public PlayerCombatWeapon getWeapon() {
        return weapon;
    }

    /**
     * @return The special attack bar helper.
     */
    public PlayerWeaponSpecialBar getSpecialBar() {
        return specialBar;
    }

    /**
     * @return The active combat style definition.
     */
    public CombatStyleDefinition getStyleDef() {
        return weapon.getStyleDef();
    }

    /**
     * @return The current ammo definition.
     */
    public AmmoDefinition getAmmoDef() {
        return ranged.getAmmo();
    }

    /**
     * @return The ranged combat helper.
     */
    public PlayerRangedCombat getRanged() {
        return ranged;
    }

    /**
     * @return The magic combat helper.
     */
    public PlayerMagicCombat getMagic() {
        return magic;
    }

    /**
     * @return The active combat stance.
     */
    public CombatStance getStance() {
        return weapon.getStyleDef().getStance();
    }

    /**
     * @return The cached first attack, or {@code null} if none is set.
     */
    public CombatAttack<Player> getFirstAttack() {
        if (involvesInactivePlayer(firstAttack)) {
            setFirstAttack(null);
        }
        return firstAttack;
    }

    /**
     * Associates preparation created while resolving an interaction with that action's lifetime.
     * A newer action's preparation is left alone when an older action finishes.
     *
     * @param owner The action owning the approach or deferred listener execution.
     * @param target The interaction target.
     */
    public void claimFirstAttack(Action<?> owner, Mob target) {
        if (firstAttackOwner == null && firstAttack != null && firstAttack.getVictim() == target) {
            firstAttackOwner = owner;
        }
    }

    /**
     * Transfers preparation from an approach to its deferred listener action.
     *
     * @param previous The action completing the approach.
     * @param next The action that will execute the listeners.
     */
    public void transferFirstAttack(Action<?> previous, Action<?> next) {
        if (firstAttackOwner == previous) {
            firstAttackOwner = next;
        }
    }

    /**
     * Ends an interaction's preparation, retaining it only when a live combat action accepted that exact target.
     * Combat consumes the prepared attack normally and clears any unused preparation when its action finishes.
     *
     * @param owner The approach or deferred listener action that has finished.
     */
    public void finishFirstAttack(Action<?> owner) {
        if (firstAttackOwner == owner) {
            firstAttackOwner = null;
            if (firstAttack != null && (getTarget() != firstAttack.getVictim() ||
                    player.getActions().first(CombatAction.class) == null)) {
                setFirstAttack(null);
            }
        }
    }

    /**
     * Sets the cached first attack and captures the current selection inputs used to validate its reuse.
     * Clearing the attack also clears its snapshot.
     *
     * @param firstAttack The first attack to cache, or {@code null} to clear it.
     */
    public void setFirstAttack(CombatAttack<Player> firstAttack) {
        firstAttack = involvesInactivePlayer(firstAttack) ? null : firstAttack;
        this.firstAttack = firstAttack;
        firstAttackOwner = null;
        firstAttackSelection = this.firstAttack == null ? null : captureAttackSelection();
    }
}
