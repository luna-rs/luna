package io.luna.game.model.mob.combat.state;

import io.luna.game.model.def.CombatStyleDefinition;
import io.luna.game.model.def.WeaponDefinition;
import io.luna.game.model.def.WeaponTypeDefinition;
import io.luna.game.model.item.Equipment;
import io.luna.game.model.item.Item;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.combat.CombatStance;
import io.luna.game.model.mob.combat.CombatStyle;
import io.luna.game.model.mob.combat.SpecialAttackType;
import io.luna.game.model.mob.combat.Weapon;
import io.luna.game.model.mob.varp.Varp;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/**
 * Holds a player's currently resolved combat weapon state.
 * <p>
 * This type acts as a cached view over the player's equipped weapon and exposes the active {@link WeaponDefinition},
 * {@link WeaponTypeDefinition}, and selected {@link CombatStyleDefinition} used by the combat system.
 * <p>
 * When no weapon is equipped, this instance falls back to the unarmed definitions.
 *
 * @author lare96
 */
public final class PlayerCombatWeapon {

    /**
     * The player that owns this combat weapon state.
     */
    private final Player player;

    /**
     * The resolved weapon definition for the currently equipped weapon.
     * <p>
     * This defaults to {@link WeaponDefinition#getUnarmed()} when no weapon is equipped or when the equipped item has
     * no matching definition.
     */
    private WeaponDefinition def;

    /**
     * The resolved weapon type definition for the currently equipped weapon.
     * <p>
     * This defaults to {@link WeaponTypeDefinition#getUnarmed()} when no weapon is equipped or when the equipped item
     * has no matching definition.
     */
    private WeaponTypeDefinition typeDef;

    /**
     * The currently selected combat style definition for the equipped weapon type.
     */
    private CombatStyleDefinition styleDef;

    /**
     * Explicit choices by weapon type. An automatic fallback must not replace a player's choice.
     */
    private final EnumSet<CombatStyle> selectedStyles = EnumSet.noneOf(CombatStyle.class);

    /**
     * The last deliberate selection, used when trying a new weapon type.
     */
    private CombatStyleDefinition preferredStyle;

    /**
     * The resolved special attack type for the currently equipped weapon.
     * <p>
     * This is looked up from the equipped weapon's item identifier during {@link #resolveWeapon()} and
     * will be {@code null} when the player is unarmed or when the weapon has no registered special attack type.
     */
    private SpecialAttackType specialAttackType;

    /**
     * Creates a new {@link PlayerCombatWeapon} for {@code player}.
     * <p>
     * New instances begin in the unarmed state with the default unarmed punch style selected.
     *
     * @param player The player that owns this combat weapon state.
     */
    public PlayerCombatWeapon(Player player) {
        this.player = player;
        def = WeaponDefinition.getUnarmed();
        typeDef = WeaponTypeDefinition.getUnarmed();
        styleDef = requireNonNull(CombatStyleDefinition.ALL.get(CombatStyle.UNARMED_PUNCH));
        preferredStyle = styleDef;
    }

    /**
     * Captures the selected styles and the active button for the equipped weapon in a detached save snapshot.
     */
    public Set<CombatStyle> saveStyles() {
        EnumSet<CombatStyle> styles = selectedStyles.clone();
        // An inferred button only needs saving if the stance alone would restore a different one.
        if (styleDef != findStyle(styleDef.getStance(), -1)) {
            styles.add(styleDef.getType());
        }
        return styles;
    }

    /**
     * Restores valid button choices before resolving the equipped weapon on login.
     */
    public void restoreStyles(Set<CombatStyle> styles) {
        selectedStyles.clear();
        if (styles != null) {
            selectedStyles.addAll(styles);
        }
    }

    /**
     * Restores the equipped style on login, using the saved stance for older saves.
     */
    public void refreshWeapon(CombatStance lastStance) {
        resolveWeapon();
        preferredStyle = findStyle(lastStance, -1);
        styleDef = preferredStyle;
        if (lastStance != null) {
            selectedStyles.add(styleDef.getType());
        }
    }

    /**
     * Restores the chosen style on a weapon switch, matching the preferred stance on first use.
     */
    public void refreshWeapon() {
        // A weapon change cancels pending specials even when the player switches back within one tick.
        player.getCombat().getSpecialBar().forceOff();
        resolveWeapon();
        styleDef = findStyle(preferredStyle.getStance(), preferredStyle.getConfig());
    }

    /**
     * Resolves the equipped weapon and its special attack, falling back to unarmed.
     */
    private void resolveWeapon() {
        Item weaponItem = player.getEquipment().get(Equipment.WEAPON);
        if (weaponItem == null) {
            def = WeaponDefinition.getUnarmed();
            typeDef = WeaponTypeDefinition.getUnarmed();
        } else {
            Optional<WeaponDefinition> optionalWeaponDef = WeaponDefinition.ALL.get(weaponItem.getId());
            def = optionalWeaponDef.orElse(WeaponDefinition.getUnarmed());
            typeDef = optionalWeaponDef.map(WeaponDefinition::getTypeDef)
                    .orElse(WeaponTypeDefinition.getUnarmed());
        }

        specialAttackType = weaponItem == null ? null : SpecialAttackType.IDS.get(weaponItem.getId());
    }

    /**
     * Uses the saved choice first, then matches stance and button position for unfamiliar weapons.
     */
    private CombatStyleDefinition findStyle(CombatStance stance, int config) {
        CombatStyleDefinition match = null;
        for (CombatStyleDefinition style : typeDef.getStyles()) {
            if (selectedStyles.contains(style.getType())) {
                return style;
            }
            if (style.getStance() == stance && (match == null || style.getConfig() == config)) {
                match = style;
            }
        }
        return match != null ? match : typeDef.getStyles().get(0);
    }

    /**
     * Changes the selected combat style based on an interface button click.
     * <p>
     * This method searches the current weapon type's available styles for one whose
     * {@link CombatStyleDefinition#getButton()} matches {@code buttonIdClicked}. If a match is found, {@link #styleDef}
     * is updated to that style. Otherwise, the current style remains unchanged.
     *
     * @param buttonIdClicked The button identifier that was clicked on the combat interface.
     */
    public void changeStyle(int buttonIdClicked) {
        for (CombatStyleDefinition style : typeDef.getStyles()) {
            if (style.getButton() == buttonIdClicked) {
                styleDef = style;
                preferredStyle = style;
                for (CombatStyleDefinition option : typeDef.getStyles()) {
                    selectedStyles.remove(option.getType());
                }
                selectedStyles.add(style.getType());
                break;
            }
        }
        refreshStyleButton();
    }

    /**
     * Refreshes the combat style selection varp on the client.
     * <p>
     * The config value is taken from the currently selected {@link #styleDef} and sent using the combat-style varp so
     * the weapon interface highlights the active attack style button.
     */
    public void refreshStyleButton() {
        int config = styleDef.getConfig();
        player.sendVarp(new Varp(43, config));
    }

    /**
     * @return The owning player.
     */
    public Player getPlayer() {
        return player;
    }

    /**
     * @return The current weapon id.
     */
    public int getId() {
        return def.id();
    }

    /**
     * @return The current attack range.
     */
    public int getRange() {
        return styleDef.getRange();
    }

    /**
     * @return The attack speed in ticks for the active style.
     */
    public int getSpeed() {
        return getSpeed(styleDef);
    }

    /**
     * @return The attack interval in ticks for the supplied style with this weapon equipped.
     */
    public int getSpeed(CombatStyleDefinition style) {
        // Karil's crossbow uses the regular crossbow interface and range at every usable charge level.
        return switch (getId()) {
            case 4734, 4934, 4935, 4936, 4937 -> style.getType() == CombatStyle.CROSSBOW_RAPID ? 3 : 4;
            default -> style.getSpeed();
        };
    }

    /**
     * @return {@code true} if the active style attacks beyond standard melee distance, otherwise {@code false}.
     */
    public boolean isRanged() {
        return getRange() > 2;
    }

    /**
     * @return The current weapon type.
     */
    public Weapon getType() {
        return typeDef.getType();
    }

    /**
     * @return The current weapon definition.
     */
    public WeaponDefinition getDef() {
        return def;
    }

    /**
     * @return The current weapon type definition.
     */
    public WeaponTypeDefinition getTypeDef() {
        return typeDef;
    }

    /**
     * @return The current combat style definition.
     */
    public CombatStyleDefinition getStyleDef() {
        return requireNonNull(styleDef, "Combat style definition should never be null.");
    }

    /**
     * @return The current special attack type, or {@code null} if the equipped weapon has no special attack.
     */
    public SpecialAttackType getSpecialAttackType() {
        return specialAttackType;
    }

    /**
     * Sets the resolved special attack type for this combat weapon state.
     * <p>
     * This can be used to override or manually update the special attack mapping after the weapon state has been
     * refreshed.
     *
     * @param specialAttackType The new special attack type, or {@code null} if none should be active.
     */
    public void setSpecialAttackType(SpecialAttackType specialAttackType) {
        this.specialAttackType = specialAttackType;
    }
}
