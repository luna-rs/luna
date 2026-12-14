package io.luna.game.model.mob.combat.attack;

import engine.combat.status.hooks.PoisonStatusEffect;
import game.combat.BarrowsEquipmentSet;
import game.content.duelArena.DuelController;
import game.item.degradable.DegradableEquipmentHandler;
import game.player.Sound;
import io.luna.game.model.LocalProjectile;
import io.luna.game.model.Position;
import io.luna.game.model.def.AmmoDefinition;
import io.luna.game.model.def.CombatStyleDefinition;
import io.luna.game.model.def.EquipmentPoisonDefinition;
import io.luna.game.model.def.WeaponSoundDefinition;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.item.Item;
import io.luna.game.model.mob.Mob;
import io.luna.game.model.mob.Npc;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.block.Graphic;
import io.luna.game.model.mob.combat.CombatFormula;
import io.luna.game.model.mob.combat.CombatStance;
import io.luna.game.model.mob.combat.AmmoType;
import io.luna.game.model.mob.combat.RangedAmmoRecovery;
import io.luna.game.model.mob.combat.damage.CombatDamage;
import io.luna.game.model.mob.combat.damage.CombatDamageRequest;
import io.luna.game.model.mob.combat.damage.CombatDamageType;
import io.luna.game.model.mob.combat.state.PlayerCombatContext;
import io.luna.util.RandomUtils;
import io.luna.util.Rational;

import java.util.Set;
import java.util.function.BiFunction;

/**
 * A {@link RangedCombatAttack} implementation for ranged attacks performed by {@link Player}s.
 * <p>
 * This specialization selects a verified launch sound and captures the stance and poison source before ammunition
 * is consumed. Experience is awarded when the shot launches, from the hit capped to the victim's health at that
 * moment, unless the victim's defence hooks may change the hit on arrival; then it is awarded on delivery (see
 * {@link CombatAttack#awardLaunchExperience(CombatDamage)}). Poison is applied when damage is delivered, using the
 * damage capped to the victim's remaining health. Equipment changes during projectile flight therefore do not
 * change the captured poison source.
 *
 * @author lare96
 */
public class PlayerRangedCombatAttack extends RangedCombatAttack<Player> {

    /**
     * Revision 377 NPC definitions with the Lost City demonbane flag.
     */
    private static final Set<Integer> DEMONBANE_TARGETS = Set.of(82, 83, 84, 667, 677, 752, 879, 934, 998, 999,
            1000, 1615);

    /**
     * The stance captured at launch for allocating experience.
     */
    private CombatStance attackStance;

    /**
     * The ammunition or thrown weapon's poison definition captured before consumption, or {@code null} if unpoisoned.
     */
    private EquipmentPoisonDefinition poison;

    /**
     * The complete Barrows set captured before consuming ammunition.
     */
    private BarrowsEquipmentSet barrowsSet;

    /**
     * The ammunition definition captured before consumption, retained for special attacks and delayed secondary hits.
     */
    private AmmoDefinition launchedAmmo;

    /**
     * The visible Ranged level captured before consumption for secondary-hit damage formulas.
     */
    private int launchedRangedLevel;

    /**
     * The ranged offensive roll captured before consumption, including prayer, stance, and equipment bonuses.
     */
    private int launchedAttackRoll;

    /**
     * The primary target's immutable position captured at launch for secondary-hit searches.
     */
    private Position launchedTargetPosition;

    /**
     * The single recoverable item consumed during preparation, before its equipment slot can change.
     */
    private Item firedAmmunition;

    /**
     * Recovery ownership created only when the prepared shot actually launches.
     */
    private RangedAmmoRecovery ammoRecovery;

    /**
     * The chance for a successful poisonous ranged hit to apply poison to the victim.
     */
    private static final Rational RANGED_POISON_CHANCE = new Rational(1, 8);

    /**
     * The active ranged combat style definition used for animation and attack speed.
     */
    protected final CombatStyleDefinition style;

    /**
     * The resolved ammunition definition used for graphics, projectile data, and poison source resolution.
     */
    protected final AmmoDefinition ammo;

    /**
     * Creates a new {@link PlayerRangedCombatAttack} using the supplied resolved combat style and ammunition
     * definitions.
     *
     * @param attacker The player performing the ranged attack.
     * @param victim The mob receiving the ranged attack.
     * @param style The active combat style definition that supplies the animation and attack speed.
     * @param ammo The ammo definition that supplies the projectile and graphics data.
     */
    public PlayerRangedCombatAttack(Player attacker, Mob victim, CombatStyleDefinition style, AmmoDefinition ammo) {
        super(attacker, victim, attacker.getCombat().getAttackAnimation(CombatDamageType.RANGED),
                ammo.getStartGraphic(), ammo.getProjectile(), ammo.getEndGraphic(),
                style.getSpeed(), style.getRange());
        this.style = style;
        this.ammo = ammo;
    }

    /**
     * Creates a new {@link PlayerRangedCombatAttack} using the attacker's currently resolved ranged combat style and
     * ammunition definition.
     *
     * @param attacker The player performing the ranged attack.
     * @param victim The mob receiving the ranged attack.
     */
    public PlayerRangedCombatAttack(Player attacker, Mob victim) {
        this(attacker, victim, attacker.getCombat().getStyleDef(), attacker.getCombat().getAmmoDef());
    }

    /**
     * Creates a new {@link RangedCombatAttack}.
     *
     * @param attacker The player performing the ranged attack.
     * @param victim The mob receiving the ranged attack.
     * @param animationId The firing animation identifier.
     * @param start The graphic displayed on the attacker when the attack begins, or {@code null} if none.
     * @param projectileFunction Creates the projectile to display from attacker to victim, or {@code null} if none.
     * @param end The graphic displayed on the victim when the hit lands, or {@code null} if none.
     * @param speed The attack delay, in ticks, applied after execution.
     * @param range The attack range.
     */
    public PlayerRangedCombatAttack(Player attacker, Mob victim, int animationId, Graphic start,
                                    BiFunction<Mob, Mob, LocalProjectile> projectileFunction, Graphic end,
                                    int speed, int range) {
        super(attacker, victim, animationId, start, projectileFunction, end, speed, range);
        style = null;
        ammo = null;
    }

    @Override
    protected boolean usesProjectileTiming() {
        return ammo != null;
    }

    @Override
    public CombatDamage calculateDamage(Mob other) {
        if (ammo == null || ammo.getType() != AmmoType.HOLY_WATER || !(other instanceof Npc npc)) {
            return super.calculateDamage(other);
        }
        var request = CombatDamageRequest.builder(attacker, other, CombatDamageType.RANGED);
        if (DEMONBANE_TARGETS.contains(npc.getId())) {
            int maxHit = attacker.getCombat().getDefaultMaxHit(CombatDamageType.RANGED);
            request.setBaseMaxHit(maxHit * 16 / 10 + (npc.getId() == 934 ? 5 : 0));
        } else {
            request.setBaseMaxHit(0);
        }
        return request.build().resolve();
    }

    /**
     * Resolves the verified ordinary ranged sound from equipment and style before attack processing.
     * Special attack builders override this selection with their configured launch sound.
     *
     * @return The ordinary launch sound, or {@code null} when this weapon or style is unverified.
     */
    @Override
    protected Sound getAttackSound() {
        return WeaponSoundDefinition.resolve(attacker.getEquipment().computeIdForIndex(Equipment.WEAPON),
                attacker.getCombat().getStyleDef(), CombatDamageType.RANGED);
    }

    @Override
    public CombatDamage onAttack(CombatDamage damage) {
        barrowsSet = BarrowsEquipmentSet.find(attacker);
        PlayerCombatContext combat = attacker.getCombat();
        attackStance = combat.getStance();
        AmmoDefinition loadedAmmo = combat.getAmmoDef();
        launchedAmmo = loadedAmmo;
        launchedRangedLevel = attacker.skill(Skill.RANGED).getLevel();
        launchedAttackRoll = CombatFormula.calculateRangedAttackRoll(attacker);
        launchedTargetPosition = victim.getPosition();
        int poisonSlot = loadedAmmo.isAmmoless() ? Equipment.WEAPON : Equipment.AMMUNITION;
        int poisonId = attacker.getEquipment().computeIdForIndex(poisonSlot);
        poison = EquipmentPoisonDefinition.ALL.get(poisonId).orElse(null);
        Item loadedItem = attacker.getEquipment().get(poisonSlot);
        firedAmmunition = null;
        if (!combat.getRanged().removeAmmo()) {
            // Prevent the attack from continuing if we're lacking arrows or have an incompatible weapon.
            return null;
        }
        if (loadedItem != null && loadedAmmo.getType() != AmmoType.BOLT_RACK &&
                loadedAmmo.getType() != AmmoType.CRYSTAL_ARROW &&
                !(loadedAmmo.getType() == AmmoType.HOLY_WATER &&
                        attacker.getControllers().getPrimary() instanceof DuelController) &&
                (loadedAmmo.isNeedsWeapon() || loadedItem.getItemDef().isStackable())) {
            firedAmmunition = new Item(loadedItem.getId(), 1);
        }
        return damage;
    }

    @Override
    public void attack() {
        ammoRecovery = RangedAmmoRecovery.launch(attacker, firedAmmunition);
        super.attack();
        if (launchedAmmo != null && launchedAmmo.getType() == AmmoType.CRYSTAL_ARROW) {
            DegradableEquipmentHandler.consumeCrystalBowCharge(attacker);
        }
    }

    @Override
    public void onProjectileLaunched() {
        super.onProjectileLaunched();
        if (recoverAmmoAtLaunch()) {
            recoverAmmo(launchedTargetPosition, getAmmoLandingDelay());
        }
    }

    @Override
    public void onProjectileFinished(boolean interrupted) {
        if (interrupted) {
            recoverAmmo(launchedTargetPosition, 0);
        }
    }

    /**
     * Allows rebound specials to retain the single fired item until their final target is known.
     *
     * @return Whether ordinary launch handling should schedule the ammunition landing.
     */
    protected boolean recoverAmmoAtLaunch() {
        return true;
    }

    /**
     * Completes this shot's ammunition recovery once. Misses and cancelled damage still recover a paid projectile;
     * calling this for multiple rebound exits cannot duplicate the one consumed item.
     *
     * @param position The landing tile captured by the relevant projectile launch.
     * @param delay The remaining travel delay in ticks.
     */
    public final void recoverAmmo(Position position, int delay) {
        if (ammoRecovery != null) {
            ammoRecovery.land(position, delay);
        }
    }

    @Override
    public void onDamageApplied(CombatDamage damage) {
        super.onDamageApplied(damage);
        if (launchedAmmo != null && launchedAmmo.getType() == AmmoType.HOLY_WATER &&
                damage.isAccurate() && victim instanceof Npc npc && DEMONBANE_TARGETS.contains(npc.getId())) {
            Skill defence = npc.skill(Skill.DEFENCE);
            if (defence.getLevel() >= defence.getStaticLevel()) {
                defence.setLevel(Math.max(0, defence.getLevel() - defence.getLevel() / 20));
            }
        }
        if (barrowsSet != null) {
            barrowsSet.onDamageApplied(damage);
        }
        if (!damage.hasLaunchExperience()) {
            awardDamageExperience(damage);
        }
        int rawAmount = Math.max(0, damage.getRawAmount());
        if (poison != null && rawAmount > 0 && RandomUtils.roll(getPoisonChance())) {
            damage.getVictim().getStatus().add(new PoisonStatusEffect(damage.getVictim(), poison.getSeverity()), false);
        }
    }

    /**
     * Supplies the poison chance for each delivered positive hit. Specials can override the ordinary one-in-eight
     * chance while retaining the ammunition poison captured before consumption.
     *
     * @return The probability of applying the captured poison.
     */
    protected Rational getPoisonChance() {
        return RANGED_POISON_CHANCE;
    }

    @Override
    protected boolean awardsDamageExperience() {
        return true;
    }

    /**
     * Awards experience for one hit using the stance captured when this attack launched. Secondary hits can reuse
     * this allocation without repeating poison rolls or special attack arrival callbacks.
     *
     * @param damage The hit, already capped to the victim's health.
     */
    @Override
    public final void awardDamageExperience(CombatDamage damage) {
        double rawAmount = experienceDamage(damage);
        Skill ranged = attacker.skill(Skill.RANGED);
        if (attackStance == CombatStance.DEFENSIVE) {
            // Defensive ranged shares experience between RANGED and DEFENCE.
            ranged.addExperience(rawAmount * 2);
            attacker.skill(Skill.DEFENCE).addExperience(rawAmount * 2);
        } else {
            // Standard ranged styles award all combat experience to RANGED.
            ranged.addExperience(rawAmount * 4);
        }
        attacker.skill(Skill.HITPOINTS).addExperience(rawAmount * 1.33);
    }

    /**
     * @return The active ranged combat style definition used for animation and attack speed.
     */
    public CombatStyleDefinition getStyle() {
        return style;
    }

    /**
     * @return The resolved ammunition definition used for graphics, projectile data, and poison source resolution.
     */
    public AmmoDefinition getAmmo() {
        return ammo;
    }

    /**
     * Gets the ammunition used by this attack before its stack was decremented. Unlike live equipment state, this
     * snapshot survives firing the last thrown weapon and equipment changes during projectile flight.
     *
     * @return The launched ammunition definition, or {@code null} before attack processing begins.
     */
    public AmmoDefinition getLaunchedAmmo() {
        return launchedAmmo;
    }

    /**
     * @return The visible Ranged level captured during attack processing before ammunition consumption.
     */
    public int getLaunchedRangedLevel() {
        return launchedRangedLevel;
    }

    /**
     * @return The ranged offensive roll captured during attack processing before ammunition consumption.
     */
    public int getLaunchedAttackRoll() {
        return launchedAttackRoll;
    }

    /**
     * Gets the primary target's position before projectile flight. Movement by the target does not move this snapshot.
     *
     * @return The target position captured during attack processing, or {@code null} before processing begins.
     */
    public Position getLaunchedTargetPosition() {
        return launchedTargetPosition;
    }
}
