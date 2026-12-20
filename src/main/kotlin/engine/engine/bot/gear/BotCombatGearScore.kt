package engine.bot.gear

import api.bot.action.BotCombatActionHandler
import api.predef.*
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.CombatStyleDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatStance
import io.luna.game.model.mob.combat.Weapon
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Estimates ordinary combat performance from native item bonuses, skill levels and eligible attack intervals.
 * Before a target is known, candidates are compared against the same representative defence roll.
 *
 * @author lare96
 */
internal object BotCombatGearScore {
    private val rangedTypes = setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW,
        Weapon.KNIFE, Weapon.DART, Weapon.JAVELIN, Weapon.THROWN_AXE)

    fun weapon(bot: Bot, id: Int, purpose: BotGearPurpose, skill: Int? = null, ammo: Int? = null): Int {
        val definition = WeaponDefinition.ALL.get(id).orElse(null) ?: return 0
        val equipment = EquipmentDefinition.ALL.get(id).orElse(null) ?: return 0
        if (purpose == BotGearPurpose.MAGIC) {
            return if (definition.type == Weapon.STAFF)
                (64 + equipment.getBonus(EquipmentBonus.MAGIC_ATTACK.index)).coerceAtLeast(1) else 0
        }
        return physicalScores(bot, id, purpose, skill, ammo).values.maxOrNull() ?: 0
    }

    fun bestStyle(bot: Bot, id: Int, purpose: BotGearPurpose, ammo: Int? = null,
                  allowed: Collection<CombatStyleDefinition>? = null): CombatStyleDefinition? =
        physicalScores(bot, id, purpose, null, ammo).entries
            .filter { allowed == null || it.key in allowed }
            .maxByOrNull { it.value }?.key

    private fun physicalScores(bot: Bot, id: Int, purpose: BotGearPurpose, skill: Int?,
                               ammo: Int?): Map<CombatStyleDefinition, Int> {
        val definition = WeaponDefinition.ALL.get(id).orElse(null) ?: return emptyMap()
        val equipment = EquipmentDefinition.ALL.get(id).orElse(null) ?: return emptyMap()
        val ranged = purpose == BotGearPurpose.RANGED
        if (purpose !in setOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED) ||
            ranged != (definition.type in rangedTypes) ||
            definition.type in setOf(Weapon.UNARMED, Weapon.PICKAXE, Weapon.SICKLE)) return emptyMap()
        val damage = if (ranged) rangedStrength(bot, id, ammo) ?: return emptyMap()
            else equipment.getBonus(EquipmentBonus.STRENGTH.index)
        return BotCombatActionHandler.allowedStyles(bot, definition.typeDef.styles)
            .filter { style -> (skill == null || skill in style.exp) &&
                SKILL_MAGIC !in style.exp && (SKILL_RANGED in style.exp) == ranged && style.speed > 0 }
            .associateWith { style ->
                val accuracy = equipment.getBonus(if (ranged) EquipmentBonus.RANGED_ATTACK.index else style.bonus.index)
                pressure(bot, ranged, style, accuracy, damage)
            }
    }

    private fun rangedStrength(bot: Bot, weapon: Int, ammo: Int?): Int? {
        AmmoDefinition.NO_AMMO_WEAPONS[weapon]?.let { return it.strength }
        if (ammo != null) return AmmoDefinition.AMMO_REQUIRING_WEAPONS[ammo]
            ?.takeIf { weapon in it.weapons }?.strength
        // Progression may consider ammunition the account can acquire. Actual loadouts pass their supplied ammo.
        return AmmoDefinition.ALL.values.filter { definition ->
            weapon in definition.weapons && definition.ammo.any {
                EquipmentDefinition.ALL.get(it).map { equipment -> equipment.meetsAllRequirements(bot) }.orElse(false)
            }
        }.maxOfOrNull { it.strength }
    }

    private fun pressure(bot: Bot, ranged: Boolean, style: CombatStyleDefinition,
                         accuracy: Int, strength: Int): Int {
        val attackLevel = bot.skill(if (ranged) SKILL_RANGED else SKILL_ATTACK).staticLevel
        val damageLevel = bot.skill(if (ranged) SKILL_RANGED else SKILL_STRENGTH).staticLevel
        val attackStance = when (style.stance) {
            CombatStance.ACCURATE -> 3
            CombatStance.CONTROLLED -> 1
            else -> 0
        }
        val strengthStance = if (ranged) {
            if (style.stance == CombatStance.ACCURATE) 3 else 0
        } else when (style.stance) {
            CombatStance.AGGRESSIVE -> 3
            CombatStance.CONTROLLED -> 1
            else -> 0
        }
        val attackRoll = (attackLevel + attackStance + 8.0) * (accuracy + 64).coerceAtLeast(1)
        val defenceRoll = (attackLevel + 8.0) * (64 + attackLevel / 2)
        val hitChance = if (attackRoll > defenceRoll)
            1.0 - (defenceRoll + 2.0) / (2.0 * (attackRoll + 1.0))
            else attackRoll / (2.0 * (defenceRoll + 1.0))
        val rawHit = (damageLevel + strengthStance + 8.0) * (strength + 64).coerceAtLeast(1) / 640.0
        val maxHit = floor(0.5 + rawHit).coerceAtLeast(1.0)
        // A small fractional tie-break recognises improvements just below a whole maximum hit.
        return (1000 * hitChance * (maxHit + rawHit * 0.02) / (2 * style.speed)).roundToInt().coerceAtLeast(1)
    }

    fun armour(definition: EquipmentDefinition, purpose: BotGearPurpose): Int {
        fun bonus(type: EquipmentBonus) = definition.getBonus(type.index)
        val attack = when (purpose) {
            BotGearPurpose.RANGED -> bonus(EquipmentBonus.RANGED_ATTACK)
            BotGearPurpose.MAGIC -> bonus(EquipmentBonus.MAGIC_ATTACK)
            else -> maxOf(bonus(EquipmentBonus.STAB_ATTACK), bonus(EquipmentBonus.SLASH_ATTACK),
                bonus(EquipmentBonus.CRUSH_ATTACK))
        }
        val physicalDefence = (bonus(EquipmentBonus.STAB_DEFENCE) + bonus(EquipmentBonus.SLASH_DEFENCE) +
            bonus(EquipmentBonus.CRUSH_DEFENCE)) / 3
        val defence = physicalDefence + bonus(EquipmentBonus.RANGED_DEFENCE) + bonus(EquipmentBonus.MAGIC_DEFENCE)
        val strength = if (purpose == BotGearPurpose.MELEE) bonus(EquipmentBonus.STRENGTH) else 0
        val accuracyWeight = if (purpose == BotGearPurpose.MELEE) 5 else 12
        return accuracyWeight * attack + defence + 12 * strength + 3 * bonus(EquipmentBonus.PRAYER)
    }
}
