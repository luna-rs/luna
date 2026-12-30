package engine.bot.coordinator

import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplySources
import api.bot.action.CombatLoadout
import api.bot.action.food.BotFood
import api.bot.action.trading.BotCashBudget
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTrainingSupplies
import api.bot.script.BotScript
import api.predef.*
import engine.bot.coordinator.skill.PrayerBonePurchases
import engine.bot.coordinator.skill.PrayerScriptFactory
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.skills.PrayerBoneStock
import game.skill.prayer.Bone
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.Weapon
import kotlin.time.Duration

/**
 * Starts bounded native combat work that can advance a bot's specific level aim.
 *
 * @author lare96
 */
object BotAimCombat {
    private const val STAFF_OF_AIR = 1381
    private val rangedGear = setOf(BotGearPurpose.RANGED)

    /**
     * Checks current level, supplies and known camp access without selecting a script or buying gear.
     */
    fun readiness(bot: Bot, skill: Int): Double {
        val purpose = combatPurpose(skill)
        if (purpose == null && skill != SKILL_PRAYER || !BotCombatActionHandler.wantsToTrain(bot, skill)) return 0.0
        if (skill == SKILL_PRAYER) {
            if (Bone.entries.any { PrayerBoneStock.owned(bot, it.id) > 0 }) return 1.0
            return if (CombatCoordinator.prayerHunt(bot) != null || PrayerBonePurchases.select(bot) != null)
                0.4 else 0.0
        }
        val selected = discipline(bot, skill, purpose) ?: return 0.0
        if (!CombatCoordinator.hasAimCamp(bot, selected)) return 0.0
        return when (selected) {
            BotGearPurpose.MELEE -> if (CombatLoadout.hasAllowedStyle(bot, WeaponDefinition.getUnarmed(), skill)) 1.0 else 0.0
            BotGearPurpose.RANGED -> when {
                skill == SKILL_DEFENCE || hasRangedKit(bot, skill) -> 1.0
                skill == SKILL_RANGED && WeaponDefinition.ALL.get(841).orElse(null)?.let {
                    CombatLoadout.hasAllowedStyle(bot, it, skill)
                } == true -> 1.0
                else -> 0.0
            }
            BotGearPurpose.MAGIC -> when {
                CombatLoadout.hasOwnedSpell(bot, bot.spellbook) ||
                    bot.spellbook != Spellbook.REGULAR && CombatLoadout.hasOwnedSpell(bot, Spellbook.REGULAR) -> 1.0
                canBuyStarterMagicKit(bot) -> 1.0
                else -> 0.0
            }
            else -> 0.0
        }
    }

    /**
     * Lets the usual food errand run without queuing an unrestricted combat roll when it ends.
     */
    fun food(bot: Bot, skill: Int): BotCoordinator? =
        if (combatPurpose(skill) != null) BotFood.beforeAimFight(bot) else null

    /**
     * Starts Prayer or an ordinary NPC camp visit committed to the selected combat skill.
     */
    fun work(bot: Bot, skill: Int, duration: Duration): BotScript? {
        val basePurpose = combatPurpose(skill)
        if (basePurpose == null && skill != SKILL_PRAYER || duration <= Duration.ZERO ||
            !BotScript.ActionSafety.COMBAT.allows(bot) || !BotCombatActionHandler.wantsToTrain(bot, skill)) return null
        if (skill == SKILL_PRAYER) return PrayerScriptFactory.getProductionScript(bot, duration, duration * 2 / 3)
        val purpose = discipline(bot, skill, basePurpose) ?: return null
        val loadout = if (purpose == BotGearPurpose.MAGIC) {
            magicKit(bot) ?: if (canBuyStarterMagicKit(bot)) {
                CombatLoadout(arrayOfNulls(14), CombatSpell.WIND_STRIKE.def)
            } else null
        } else if (skill == SKILL_RANGED) RangedTrainingPlan.stocked(bot, duration)
        else CombatLoadout.find(bot, purpose, trainingSkill = skill,
            allowUnarmed = purpose == BotGearPurpose.MELEE)
        return loadout?.let { CombatCoordinator.aimTrainingScript(bot, skill, purpose, it, duration) }
    }

    internal fun rememberRangedShortage(bot: Bot, training: Boolean = true): Boolean {
        val skill = SKILL_RANGED.takeIf { training }
        val ammo = obtainableRangedAmmo(bot, skill) ?: CombatLoadout.missingAmmunition(bot, skill) ?: return false
        val rounds = listOf(Item(ammo, 100))
        BotTradeIntentions.recordSupplies(bot, rounds, stockTarget = 500)
        if (training) BotTrainingSupplies.remember(bot, SKILL_RANGED, rounds)
        return true
    }

    /**
     * An empty loadout is only a dispatch placeholder. The ordinary NPC script must obtain
     * compatible ammunition and resolve real equipment before leaving for its camp.
     */
    internal fun rangedPreparation(bot: Bot, training: Boolean): CombatLoadout? {
        val skill = SKILL_RANGED.takeIf { training }
        rememberRangedShortage(bot, training)
        return if (obtainableRangedAmmo(bot, skill) != null) CombatLoadout(arrayOfNulls(14)) else null
    }

    internal fun obtainableRangedAmmo(bot: Bot, trainingSkill: Int?): Int? {
        val cash = BotCashBudget.optionalCoins(bot)
        return CombatLoadout.missingAmmunition(bot, trainingSkill) { id ->
            BotSupplySources.reachableQuote(bot, id, 1)?.totalCoins?.let { it <= cash } == true
        }
    }

    internal fun aimDiscipline(bot: Bot, skill: Int): BotGearPurpose? =
        discipline(bot, skill, combatPurpose(skill))

    private fun combatPurpose(skill: Int): BotGearPurpose? = when (skill) {
        SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE -> BotGearPurpose.MELEE
        SKILL_RANGED -> BotGearPurpose.RANGED
        SKILL_MAGIC -> BotGearPurpose.MAGIC
        else -> null
    }

    private fun discipline(bot: Bot, skill: Int, purpose: BotGearPurpose?): BotGearPurpose? =
        if (skill == SKILL_DEFENCE && bot.ranged.staticLevel > maxOf(bot.attack.staticLevel, bot.strength.staticLevel) &&
            hasRangedKit(bot, skill)) BotGearPurpose.RANGED else purpose

    private fun hasRangedKit(bot: Bot, skill: Int): Boolean = bot.itemTracker.entrySet().any { entry ->
        val id = entry.element
        val gear = BotGearSelector.ALL_GEAR_IDS.value[id] ?: return@any false
        if (!BotEquipmentPreferences.supports(gear, rangedGear)) return@any false
        val weapon = WeaponDefinition.ALL.get(id).orElse(null) ?: return@any false
        if (EquipmentDefinition.ALL.get(id).orElse(null)?.meetsAllRequirements(bot) != true ||
            !CombatLoadout.hasAllowedStyle(bot, weapon, skill)) return@any false
        when (weapon.type) {
            in CombatLoadout.thrown -> id in AmmoDefinition.NO_AMMO_WEAPONS
            Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW ->
                id in AmmoDefinition.NO_AMMO_WEAPONS || CombatLoadout.ammunition(bot, id) != null
            else -> false
        }
    }

    private fun magicKit(bot: Bot): CombatLoadout? =
        CombatLoadout.find(bot, BotGearPurpose.MAGIC)
            ?: if (bot.spellbook == Spellbook.REGULAR) null
            else CombatLoadout.find(bot, BotGearPurpose.MAGIC, spellbook = Spellbook.REGULAR)

    private fun canBuyStarterMagicKit(bot: Bot): Boolean {
        val supplies = CombatLoadout.runeCosts(CombatSpell.WIND_STRIKE.def, STAFF_OF_AIR) + (STAFF_OF_AIR to 1)
        val wallet = BotCashBudget.optionalCoins(bot)
        var cost = 0L
        for ((id, amount) in supplies) {
            val missing = amount - bot.itemTracker.count(id)
            if (missing <= 0) continue
            val native = BotSupplySources.reachableQuote(bot, id, missing)?.takeIf { it.quantity >= missing }?.totalCoins
            val quote = native ?: return false
            if (quote > wallet - cost) return false
            cost += quote
        }
        return true
    }
}
