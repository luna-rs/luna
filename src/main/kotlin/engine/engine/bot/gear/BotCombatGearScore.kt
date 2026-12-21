package engine.bot.gear

import api.bot.action.BotCombatActionHandler
import api.bot.action.CombatLoadout
import api.predef.*
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.CombatStyleDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.NpcCombatDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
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

    private val npcProfiles by lazy {
        NpcCombatDefinition.ALL.mapNotNull { profile ->
            NpcDefinition.ALL.get(profile.id()).orElse(null)?.name?.let { it to profile }
        }.groupBy({ it.first }, { it.second })
    }

    /**
     * Estimates relative sustainable damage XP using the supplied outfit and native NPC profiles.
     * Expected damage lost to overkill and ordinary incoming damage reduce the rate.
     */
    fun rangedCamp(bot: Bot, loadout: CombatLoadout, names: Collection<String>): Double {
        val weapon = loadout.gear[Equipment.WEAPON] ?: return 0.0
        val ammo = loadout.gear[Equipment.AMMUNITION]
        val strength = rangedStrength(bot, weapon, ammo) ?: return 0.0
        val style = bestStyle(bot, weapon, BotGearPurpose.RANGED, ammo) ?: return 0.0
        val equipment = loadout.gear.filterNotNull().mapNotNull { EquipmentDefinition.ALL.get(it).orElse(null) }
        fun bonus(type: EquipmentBonus) = equipment.sumOf { it.getBonus(type.index) }
        val accuracy = bonus(EquipmentBonus.RANGED_ATTACK)
        val defence = minOf(bonus(EquipmentBonus.STAB_DEFENCE), bonus(EquipmentBonus.SLASH_DEFENCE),
            bonus(EquipmentBonus.CRUSH_DEFENCE))
        val level = bot.skill(SKILL_RANGED).staticLevel + if (style.stance == CombatStance.ACCURATE) 3 else 0
        return names.flatMap { npcProfiles[it].orEmpty() }.filter { it.hitpoints > 0 }
            .map { npc ->
                rangedCampRate(level, accuracy, strength, style.speed, npc.defenceLevel, npc.rangedDefenceBonus,
                    npc.hitpoints, bot.skill(SKILL_DEFENCE).staticLevel, defence, npc.attackLevel,
                    npc.attackBonus, npc.maximumHit, npc.attackSpeed)
            }.average().takeIf { it.isFinite() } ?: 0.0
    }

    internal fun rangedCampRate(level: Int, accuracy: Int, strength: Int, speed: Int,
                                defenceLevel: Int, rangedDefence: Int, hitpoints: Int,
                                ownDefenceLevel: Int, ownDefence: Int, enemyAttackLevel: Int,
                                enemyAttack: Int, enemyMaxHit: Int, enemySpeed: Int): Double {
        fun chance(attack: Double, defence: Double) = if (attack > defence)
            1.0 - (defence + 2.0) / (2.0 * (attack + 1.0)) else attack / (2.0 * (defence + 1.0))
        val attack = (level + 8.0) * (accuracy + 64).coerceAtLeast(1)
        val defence = (defenceLevel + 9.0) * (rangedDefence + 64).coerceAtLeast(1)
        val maxHit = floor(0.5 + (level + 8.0) * (strength + 64).coerceAtLeast(1) / 640.0)
            .coerceAtLeast(1.0)
        val hp = hitpoints.toDouble().coerceAtLeast(1.0)
        val expectedHit = if (maxHit <= hp) maxHit / 2.0
            else (hp * (hp + 1) / 2.0 + (maxHit - hp) * hp) / (maxHit + 1.0)
        val outgoing = chance(attack, defence) * expectedHit / speed.coerceAtLeast(1)
        val enemyRoll = (enemyAttackLevel + 9.0) * (enemyAttack + 64).coerceAtLeast(1)
        val playerDefence = (ownDefenceLevel + 8.0) * (ownDefence + 64).coerceAtLeast(1)
        val incoming = chance(enemyRoll, playerDefence) * enemyMaxHit.coerceAtLeast(0) /
            (2.0 * enemySpeed.coerceAtLeast(1))
        return if (outgoing > 0) outgoing / (1.0 + incoming / outgoing) else 0.0
    }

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

    /**
     * The ranged strength of a weapon with its ammunition, or with the best that this account may use if none is given.
     */
    fun rangedStrength(bot: Bot, weapon: Int, ammo: Int?): Int? {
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
