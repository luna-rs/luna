package api.bot.script

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.totalItemAmount
import engine.bot.coordinator.BotAimCombat
import engine.bot.coordinator.CombatCoordinator
import engine.bot.coordinator.GeneralProfitCoordinator
import engine.bot.coordinator.RangedTrainingPlan
import engine.bot.gear.RangedEquipmentUpkeep
import engine.bot.coordinator.skill.BotAimJobs
import engine.bot.coordinator.skill.SkillingCoordinator.Companion.profitMode
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.NpcDropGatheringScript
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import io.luna.game.model.mob.bot.memory.BotOutlookMemory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Follows one level aim across native work and supply steps at the brain's ordinary decision boundary.
 * The stint ends at logout. The existing goal memory retains its credited play time and outcome.
 *
 * @author lare96
 */
object BotAim {

    private val supplyBudget = 12.minutes

    private var Bot.stint by Attr.nullableObj(Stint::class)

    private enum class End {
        REACHED, AIM_CHANGED, BAD_DEATH, TIME_LIMIT, VISIT_COMPLETE, NO_PROGRESS, NO_WORK, AWAITING_HARVEST, AWAITING_AMMUNITION, LOGOUT
    }

    private class Stint(val skill: Int, val target: Int, val budget: Duration, val startExperience: Double) {
        private val startedAt = System.nanoTime()
        var step: Step? = null
        var emptySteps = 0
        var seekSupplies = false
        var preparedForFight = false
        var windingDown: BotScript? = null
        var badDeath = false

        fun remaining() = (budget - (System.nanoTime() - startedAt).nanoseconds).coerceAtLeast(Duration.ZERO)

        fun stillAimsFor(bot: Bot): Boolean {
            val goals = bot.memory.goals
            return goals.aimSkill() == skill && goals.aimTarget() == target
        }
    }

    private class Step(val script: BotScript, val started: Long, val experience: Double,
                       val inputs: Map<Int, Int>)

    /**
     * @return Whether a stint owns the current aim, including time between its native steps.
     */
    @JvmStatic
    fun inStint(bot: Bot): Boolean = bot.stint != null

    /**
     * @return Whether this script is the native step selected by the current stint.
     */
    fun ownsStep(bot: Bot, script: BotScript): Boolean {
        val owner = bot.stint?.step?.script ?: return false
        if (owner === script) return true
        val plan = (owner as? InventoryBotScript)?.productionPlan ?: return false
        return (script as? InventoryBotScript)?.productionPlan === plan
    }

    /**
     * Applies a closed step before the diary session is reviewed as a separate attempt.
     *
     * @return Whether the closing session was owned by the stint.
     */
    @JvmStatic
    fun closing(bot: Bot): Boolean {
        val stint = bot.stint ?: return false
        val ownedStep = stint.step != null
        settle(bot, stint)
        val reason = when {
            bot.skill(stint.skill).staticLevel >= stint.target -> End.REACHED
            !stint.stillAimsFor(bot) -> End.AIM_CHANGED
            stint.badDeath -> End.BAD_DEATH
            stint.remaining() <= Duration.ZERO -> End.TIME_LIMIT
            stint.emptySteps >= 2 -> End.NO_PROGRESS
            ownedStep && stint.skill == Skill.RANGED -> End.VISIT_COMPLETE
            else -> null
        }
        if (reason != null) finish(bot, stint, reason)
        return ownedStep
    }

    /**
     * Chooses the next native step after the usual recovery and food priorities have run.
     */
    @JvmStatic
    fun select(bot: Bot): BotCoordinator? {
        if (!bot.isBot || bot.isTemporary || bot.isEventBot) return null
        if (bot.inWilderness() || !BotScript.ActionSafety.NON_COMBAT.allows(bot)) {
            bot.stint?.let { finish(bot, it, End.NO_WORK) }
            return null
        }
        val goals = bot.memory.goals
        val rangedPlan = if (goals.aimSkill() == Skill.RANGED)
            RangedTrainingPlan.plan(bot, CombatCoordinator.sessionDuration(bot)) else null
        if (goals.aimSkill() == Skill.RANGED && goals.wantsStint() && rangedPlan != null) {
            RangedEquipmentUpkeep.select(bot, rangedPlan.duration)?.let { maintenance ->
                return BotCoordinator { it.scriptStack.push(maintenance) }
            }
        }
        if (goals.aimSkill() == Skill.RANGED && rangedPlan?.loadout(bot) == null) {
            bot.stint?.let { finish(bot, it, End.AWAITING_AMMUNITION) }
            if (!goals.wantsStint()) return null
            rangedPlan?.let { RangedTrainingPlan.acquisition(bot, it) }?.let { acquisition ->
                return BotCoordinator { it.scriptStack.push(acquisition) }
            }
            if (RangedTrainingPlan.needsFunding(bot) && bot.preferences.canChooseActivity(BotActivity.GENERAL_PROFIT) &&
                (bot.preferences.activities[BotActivity.GENERAL_PROFIT] ?: 0.0) > 0.0) {
                GeneralProfitCoordinator.getScript(bot)?.let { profit ->
                    return BotCoordinator {
                        it.memory.diary.begin(BotActivity.GENERAL_PROFIT.name, it.standing())
                        it.scriptStack.push(profit)
                    }
                }
            }
            return null
        }
        val mayRestock = canRestock(bot, goals.aimSkill())
        if (BotAimJobs.waitingForHarvest(bot, goals.aimSkill(), mayRestock)) {
            bot.stint?.let { finish(bot, it, End.AWAITING_HARVEST) }
            return null
        }
        val stint = bot.stint ?: run {
            if (!goals.wantsStint()) return null
            Stint(goals.aimSkill(), goals.aimTarget(), rangedPlan?.duration ?: budget(goals.drive(), goals.progress()),
                bot.skill(goals.aimSkill()).experience).also {
                bot.stint = it
                bot.log("Started aim stint for ${Skill.getName(it.skill)}.")
            }
        }
        val skill = stint.skill
        val remaining = stint.remaining()
        if (remaining <= Duration.ZERO || !stint.stillAimsFor(bot)) {
            finish(bot, stint, if (remaining <= Duration.ZERO) End.TIME_LIMIT else End.AIM_CHANGED)
            return null
        }

        val errandTime = minOf(supplyBudget, remaining)
        val essenceTime = maxOf(errandTime, remaining / 2)
        if (stint.seekSupplies && mayRestock) {
            val supply = BotAimJobs.supply(bot, skill, errandTime, essenceTime)
            if (supply != null) return step(stint, supply.script, BotActivity.TRAINING_SKILLS, supply.items)
        }

        val work = if (!Skill.isCombatSkill(skill) || skill == Skill.MAGIC) BotAimJobs.work(bot, skill, remaining)
            else null
        if (work != null) return step(stint, work, BotActivity.TRAINING_SKILLS)
        if (BotAimCombat.readiness(bot, skill) > 0.0) {
            if (!stint.preparedForFight) {
                val food = BotAimCombat.food(bot, skill)
                if (food != null) {
                    stint.preparedForFight = true
                    return food
                }
            }
            val fight = BotAimCombat.work(bot, skill, remaining)
            if (fight != null) {
                val activity = if (skill == Skill.PRAYER) BotActivity.TRAINING_SKILLS else BotActivity.TRAINING_COMBAT
                val supplies = if (skill == Skill.PRAYER && fight is NpcDropGatheringScript)
                    setOf(fight.itemId) else emptySet()
                return step(stint, fight, activity, supplies)
            }
        }
        if (!stint.seekSupplies && mayRestock) {
            val supply = BotAimJobs.supply(bot, skill, errandTime, essenceTime)
            if (supply != null) return step(stint, supply.script, BotActivity.TRAINING_SKILLS, supply.items)
        }

        finish(bot, stint, End.NO_WORK)
        return null
    }

    /**
     * Ends the active stint when death puts the bot on a bad run. Native death recovery keeps priority.
     */
    fun died(bot: Bot) {
        if (bot.memory.outlook.run() == BotOutlookMemory.Run.BAD) {
            bot.stint?.badDeath = true
        }
    }

    /**
     * Keeps the budget of a native step within its stint, allowing existing cleanup to finish.
     */
    @JvmStatic
    fun tick(bot: Bot) {
        val stint = bot.stint ?: return
        if (!stint.badDeath && stint.stillAimsFor(bot) && stint.remaining() > Duration.ZERO) return
        val script = bot.scriptStack.current() ?: return
        if (stint.windingDown === script || !ownsStep(bot, script)) return
        stint.windingDown = script
        if (script is ZonedBotScript) script.windDown(Duration.ZERO) else script.stop()
    }

    /**
     * Settles credited work before the account snapshot on logout or world shutdown.
     */
    @JvmStatic
    fun logout(bot: Bot) {
        val stint = bot.stint ?: return
        val diary = bot.memory.diary
        val owned = bot.scriptStack.scripts.filter { ownsStep(bot, it) }
        if (stint.step != null && diary.isOpen) diary.end(bot.standing())
        settle(bot, stint)
        owned.forEach(bot.scriptStack::discard)
        finish(bot, stint, End.LOGOUT)
    }

    private fun step(stint: Stint, script: BotScript, activity: BotActivity,
                     supplies: Set<Int> = emptySet()): BotCoordinator = BotCoordinator { bot ->
        val diary = bot.memory.diary
        diary.begin(activity.name, bot.standing())
        if (supplies.isEmpty()) diary.training(stint.skill)
        stint.step = Step(script, bot.memory.now(), bot.skill(stint.skill).experience,
            supplies.associateWith { bot.totalItemAmount(it) })
        stint.windingDown = null
        bot.profitMode = false
        bot.scriptStack.push(script)
    }

    private fun settle(bot: Bot, stint: Stint) {
        val step = stint.step ?: return
        stint.step = null
        stint.preparedForFight = false

        val gainedExperience = bot.skill(stint.skill).experience > step.experience
        val gainedInputs = step.inputs.any { (id, amount) -> bot.totalItemAmount(id) > amount }
        if (gainedExperience || gainedInputs) {
            bot.memory.goals.recordStintWork(stint.skill, stint.target, bot.memory.now() - step.started)
            stint.emptySteps = 0
        } else {
            stint.emptySteps++
        }
        stint.seekSupplies = step.inputs.isEmpty() && !gainedExperience
    }

    private fun finish(bot: Bot, stint: Stint, reason: End) {
        bot.stint = null
        val gainedExperience = bot.skill(stint.skill).experience > stint.startExperience
        if (stint.stillAimsFor(bot) && (gainedExperience || reason != End.AWAITING_HARVEST)) {
            bot.memory.goals.stintEnded(gainedExperience)
        }
        bot.log("Ended aim stint for ${Skill.getName(stint.skill)} with $reason, experience gained: $gainedExperience.")
    }

    internal fun budget(drive: Double, progress: Double): Duration =
        (50.0 + 60.0 * ((drive - 0.35) / 0.55).coerceIn(0.0, 1.0) +
            30.0 * progress.coerceIn(0.0, 1.0)).minutes

    /**
     * @return Whether the bot may fetch supplies for its aim in [skill]. Every bot may, except that Farming leaves
     * shopping to bots that plan ahead. Those bots also pick aims they have yet to buy for, and stock up further.
     */
    private fun canRestock(bot: Bot, skill: Int): Boolean = skill != Skill.FARMING || plansAhead(bot)

    internal fun plansAhead(bot: Bot): Boolean {
        val intelligence = bot.personality.intelligence
        val chance = 0.45 + 0.4 * ((if (intelligence.isFinite()) intelligence else 0.7) - 0.7)
        // A fixed account fraction keeps the planning tendency stable across attempts and logins.
        return Math.floorMod(bot.usernameHash, 1000L) < chance * 1000.0
    }
}
