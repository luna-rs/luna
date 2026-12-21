package api.bot.boss

import api.bot.bank.Supplies
import api.bot.action.CombatLoadout
import api.predef.*
import engine.bot.gear.BotCombatGearScore
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.combat.prayer.CombatPrayer
import game.bot.scripts.ChaosElementalTrip
import game.bot.scripts.GiantMoleTrip
import game.bot.scripts.KalphiteQueenTrip
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Equipment.EquipmentBonus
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
     * How many companions a bot of this confidence wants beside it to keep fighting. Higher confidence accepts one;
     * cautious bots want three. Humans never count.
     */
    fun requiredCompanions(confidence: Double): Int = when {
        !confidence.isFinite() -> 2
        confidence >= 0.7 -> 1
        confidence <= 0.3 -> 3
        else -> 2
    }

    /**
     * How many companions this bot wants beside it to keep fighting [target]. Always fewer than its party sets off
     * with, so one member that dies or runs out of food does not end the fight for everyone.
     */
    fun fightCompanions(bot: Bot, target: BossTarget): Int =
        minOf(requiredCompanions(bot.personality.confidence), target.companions - 1)

    /**
     * The bosses that bots only fight with melee.
     */
    val MELEE_ONLY = setOf(BossTarget.KBD, BossTarget.KALPHITE_QUEEN)

    /**
     * The least Hitpoints level for a boss.
     */
    fun hitpointsFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) 65 else 90
        BossTarget.KBD -> 70
        BossTarget.CHAOS_ELEMENTAL -> 80
        BossTarget.KALPHITE_QUEEN -> KalphiteQueenTrip.combatFloor(group)
    }

    /**
     * The least level in the attack style for a boss, which is the lower one of Attack and Strength for melee. Magic
     * asks for more, since its robes stop no melee hits.
     */
    fun offenceFloor(target: BossTarget, group: Boolean, purpose: BotGearPurpose = BotGearPurpose.MELEE): Int {
        val floor = when (target) {
            BossTarget.MOLE -> if (group) 65 else 90
            BossTarget.KBD -> 70
            BossTarget.CHAOS_ELEMENTAL -> 80
            BossTarget.KALPHITE_QUEEN -> KalphiteQueenTrip.combatFloor(group)
        }
        return if (purpose == BotGearPurpose.MAGIC) minOf(floor + 10, 99) else floor
    }

    /**
     * The least Defence level for a boss.
     */
    fun defenceFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) 60 else 90
        BossTarget.KBD, BossTarget.CHAOS_ELEMENTAL -> 70
        BossTarget.KALPHITE_QUEEN -> KalphiteQueenTrip.combatFloor(group)
    }

    /**
     * The least Prayer level for a boss, never below Protect from Melee, which stops every melee hit of a boss.
     */
    fun prayerFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) CombatPrayer.PROTECT_FROM_MELEE.level else 60
        BossTarget.KBD, BossTarget.CHAOS_ELEMENTAL -> CombatPrayer.PROTECT_FROM_MELEE.level
        BossTarget.KALPHITE_QUEEN -> KalphiteQueenTrip.prayerFloor(group)
    }

    /**
     * The least [weaponPower] for a boss. A rune scimitar passes for a party at the Mole and a dragon longsword at
     * the others, while slow weapons such as a rune two handed sword do too little damage. Alone at the Mole it takes
     * an abyssal whip.
     */
    fun weaponFloor(target: BossTarget, group: Boolean): Int = when (target) {
        BossTarget.MOLE -> if (group) 2_900 else 5_000
        BossTarget.KBD, BossTarget.CHAOS_ELEMENTAL, BossTarget.KALPHITE_QUEEN -> 3_500
    }

    /**
     * The least total defence bonus against each of stab, slash and crush. Adamant armour without a shield passes for
     * melee and green dragonhide for ranged. Robes have none, so nothing is asked of magic.
     */
    fun armourFloor(purpose: BotGearPurpose): Int = when (purpose) {
        BotGearPurpose.MELEE -> 100
        BotGearPurpose.RANGED -> 45
        else -> 0
    }

    /**
     * The least max hit of a spell for a boss, which is that of the wave spells.
     */
    const val SPELL_FLOOR = 20

    /**
     * How much a melee or ranged weapon adds to the damage done over time, from its accuracy, strength and speed. It
     * does not depend on levels: a rune scimitar has about 2,950, a dragon scimitar 4,250 and a whip 5,350.
     */
    fun weaponPower(bot: Bot, weapon: Int, purpose: BotGearPurpose, ammo: Int? = null): Int {
        val equipment = EquipmentDefinition.ALL.get(weapon).orElse(null) ?: return 0
        val style = BotCombatGearScore.bestStyle(bot, weapon, purpose, ammo) ?: return 0
        val ranged = purpose == BotGearPurpose.RANGED
        val strength = if (ranged) BotCombatGearScore.rangedStrength(bot, weapon, ammo) ?: return 0
            else equipment.getBonus(EquipmentBonus.STRENGTH.index)
        val accuracy = equipment.getBonus(if (ranged) EquipmentBonus.RANGED_ATTACK.index else style.bonus.index)
        return (accuracy + 64).coerceAtLeast(0) * (strength + 64).coerceAtLeast(0) / style.speed
    }

    /**
     * The total defence bonus of an outfit against the melee style it is weakest to.
     */
    fun armourDefence(gear: Iterable<Int>): Int {
        val worn = gear.mapNotNull { EquipmentDefinition.ALL.get(it).orElse(null) }
        return MELEE_DEFENCES.minOf { bonus -> worn.sumOf { it.getBonus(bonus.index) } }
    }

    private val MELEE_DEFENCES = listOf(EquipmentBonus.STAB_DEFENCE, EquipmentBonus.SLASH_DEFENCE,
        EquipmentBonus.CRUSH_DEFENCE)

    /**
     * Whether an outfit does enough damage and stops enough hits for a boss, whatever the bot's levels are.
     */
    fun gearReady(bot: Bot, target: BossTarget, group: Boolean, purpose: BotGearPurpose,
                  loadout: CombatLoadout): Boolean {
        val weapon = loadout.gear[Equipment.WEAPON] ?: return false
        val strong = if (purpose == BotGearPurpose.MAGIC) (loadout.spell?.maxHit ?: 0) >= SPELL_FLOOR
            else weaponPower(bot, weapon, purpose, loadout.gear[Equipment.AMMUNITION]) >= weaponFloor(target, group)
        return strong && armourDefence(loadout.gear.filterNotNull()) >= armourFloor(purpose) &&
            (target != BossTarget.KALPHITE_QUEEN || KalphiteQueenTrip.gearReady(loadout.gear))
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
        val floor = (if (group) target.groupReadiness else target.soloReadiness) ?: return false
        val offence = when (purpose) {
            BotGearPurpose.MELEE -> minOf(bot.attack.staticLevel, bot.strength.staticLevel)
            BotGearPurpose.RANGED -> bot.ranged.staticLevel
            else -> bot.magic.staticLevel
        }
        val readiness = minOf(bot.combatLevel, offence * 2 + 3)
        return readiness >= floor && bot.hitpoints.staticLevel >= hitpointsFloor(target, group) &&
            offence >= offenceFloor(target, group, purpose) &&
            bot.defence.staticLevel >= defenceFloor(target, group) &&
            bot.prayer.staticLevel >= prayerFloor(target, group) &&
            (target != BossTarget.KALPHITE_QUEEN || KalphiteQueenTrip.levelsReady(bot, group))
    }

    /**
     * Whether this bot may fight a boss with no other bots beside it, by its levels and by what it wears.
     */
    fun readyAlone(bot: Bot, target: BossTarget, purpose: BotGearPurpose, loadout: CombatLoadout?): Boolean =
        loadout != null && levelsReady(bot, target, false, purpose) && gearReady(bot, target, false, purpose, loadout)

    /**
     * Resolves the actual owned attack style, constraining KBD to a shield-compatible melee weapon. An outfit that is
     * not [gearReady] for the boss counts as none.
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
        return selected.takeIf { gearReady(bot, target, group, purpose, it) }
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
