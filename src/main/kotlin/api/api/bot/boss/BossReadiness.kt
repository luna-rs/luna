package api.bot.boss

import api.bot.bank.Supplies
import api.bot.action.CombatLoadout
import api.predef.*
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.ChaosElementalTrip
import game.bot.scripts.GiantMoleTrip
import game.bot.scripts.KalphiteQueenTrip
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot

/**
 * Boss-specific admission shared by solo planning, recruitment and carried combat preparation.
 * Group admission lowers level floors and food budgets; every participant still supplies its own outfit and provisions.
 *
 * @author lare96
 */
internal object BossReadiness {
    /**
     * Real cure doses accepted for a dragon trip, strongest families first.
     */
    val poisonCures = Supplies.ANTIPOISONS

    /**
     * Higher confidence accepts one companion; cautious bots require three. Humans never count.
     */
    fun requiredCompanions(confidence: Double): Int = when {
        !confidence.isFinite() -> 2
        confidence >= 0.7 -> 1
        confidence <= 0.3 -> 3
        else -> 2
    }

    /**
     * Uses the prospective participant's own confidence for recruitment and attendance checks.
     */
    fun requiredCompanions(bot: Bot): Int = requiredCompanions(bot.personality.confidence)

    /**
     * The bosses that bots only fight with melee.
     */
    val MELEE_ONLY = setOf(BossTarget.KBD, BossTarget.KALPHITE_QUEEN)

    /**
     * The least Hitpoints level for a boss.
     */
    fun hitpointsFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) 45 else 60
        BossTarget.KBD -> if (group) 50 else 65
        BossTarget.CHAOS_ELEMENTAL -> if (group) 60 else 70
        BossTarget.KALPHITE_QUEEN -> if (group) 70 else 85
    }

    /**
     * The least level in the attack style for a boss, which is the lower one of Attack and Strength for melee.
     */
    fun offenceFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) 40 else 50
        BossTarget.KBD -> if (group) 50 else 60
        BossTarget.CHAOS_ELEMENTAL -> if (group) 55 else 65
        BossTarget.KALPHITE_QUEEN -> if (group) 70 else 85
    }

    /**
     * Rejects incompatible builds and low endurance independently of owned gear or temporary boosts.
     */
    fun levelsReady(bot: Bot, target: BossTarget, group: Boolean,
                    purpose: BotGearPurpose = BotGearPurpose.MELEE): Boolean {
        if (bot.preferences.isSkiller || purpose !in setOf(BotGearPurpose.MELEE,
                BotGearPurpose.RANGED, BotGearPurpose.MAGIC)) return false
        if (target in MELEE_ONLY && purpose != BotGearPurpose.MELEE)
            return false
        val offence = when (purpose) {
            BotGearPurpose.MELEE -> minOf(bot.attack.staticLevel, bot.strength.staticLevel)
            BotGearPurpose.RANGED -> bot.ranged.staticLevel
            else -> bot.magic.staticLevel
        }
        val readiness = minOf(bot.combatLevel, offence * 2 + 3)
        if (readiness < if (group) target.groupReadiness else target.soloReadiness) return false
        return bot.hitpoints.staticLevel >= hitpointsFloor(target, group) && offence >= offenceFloor(target, group) &&
            (target != BossTarget.KALPHITE_QUEEN || KalphiteQueenTrip.levelsReady(bot, group))
    }

    /**
     * Resolves the actual owned attack style, constraining KBD to a shield-compatible melee weapon.
     */
    fun loadout(bot: Bot, target: BossTarget, group: Boolean,
                purpose: BotGearPurpose = BotGearPurpose.MELEE): CombatLoadout? {
        if (!levelsReady(bot, target, group, purpose)) return null
        val required = if (target == BossTarget.KBD) mapOf(Equipment.SHIELD to BossTripSupplies.DRAGON_SHIELD)
            else emptyMap()
        fun find(ammo: Int? = null) = CombatLoadout.find(bot, purpose, requiredEquipment = required,
            requiredAmmo = ammo, minimumCasts = if (purpose == BotGearPurpose.MAGIC) 100 else 1)
        var selected = find() ?: return null
        if (purpose == BotGearPurpose.RANGED) {
            val ammo = selected.gear[Equipment.AMMUNITION] ?: selected.gear[Equipment.WEAPON]
            if (ammo == null || bot.itemTracker.count(ammo) < 100) {
                selected = AmmoDefinition.ALL.values.asSequence().sortedByDescending { it.strength }
                    .flatMap { it.ammo.asSequence() }.distinct().filter { bot.itemTracker.count(it) >= 100 }
                    .firstNotNullOfOrNull { find(it) } ?: return null
            }
        }
        if (selected.gear[Equipment.WEAPON] == null || selected.gear[Equipment.CHEST] == null ||
            selected.gear[Equipment.LEGS] == null ||
            selected.gear.filterNotNull().any { !bot.itemTracker.contains(it) }) return null
        return selected
    }

    /**
     * Requires a complete fresh trip without creating, reserving or remotely purchasing any stock.
     */
    fun ready(bot: Bot, target: BossTarget, group: Boolean,
              purpose: BotGearPurpose = BotGearPurpose.MELEE): Boolean {
        if (target == BossTarget.KALPHITE_QUEEN) {
            val selected = loadout(bot, target, group, purpose) ?: return false
            return KalphiteQueenTrip.ready(bot, selected, group)
        }
        if (!combatReady(bot, target, group, purpose)) return false
        return when (target) {
            BossTarget.MOLE -> GiantMoleTrip.ready(bot, group)
            BossTarget.KBD -> bot.status.isAntiPoison() || poisonCures.any { bot.itemTracker.contains(it) }
            BossTarget.CHAOS_ELEMENTAL -> ChaosElementalTrip.ready(bot, group)
            else -> false
        }
    }

    /**
     * Checks the Mole's usual combat gear and healing before travel tools have been collected.
     */
    @JvmOverloads
    fun readyForMoleCombat(bot: Bot, group: Boolean, purpose: BotGearPurpose = BotGearPurpose.MELEE): Boolean =
        combatReady(bot, BossTarget.MOLE, group, purpose)

    private fun combatReady(bot: Bot, target: BossTarget, group: Boolean, purpose: BotGearPurpose): Boolean =
        loadout(bot, target, group, purpose) != null && BossFood.ownedReady(bot, target, group)
}
