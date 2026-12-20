package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import io.luna.game.model.mob.bot.Bot
import api.bot.script.BotScript
import api.bot.script.VoidBotScript
import api.bot.script.findsDangerous
import api.bot.script.findsPacked
import io.luna.game.model.mob.bot.memory.BotPlacesMemory.Resource
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.predef.*

import game.bot.scripts.BlastFurnaceBotScript
import game.bot.scripts.skills.StarterLeatherBotScript

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Base factory for creating skilling scripts for a specific skill.
 *
 * Each factory is tied to one skill, identified by [skillId], and can create either a training-focused script or a
 * profit-focused script. Subclasses decide which resources, zones, and behavior are appropriate for the bot's
 * level and objective.
 *
 * @property skillId The skill id this factory creates scripts for.
 * @author lare96
 */
abstract class SkillingScriptFactory(val skillId: Int) {

    companion object {

        /**
         * Selects the duration of a skilling session for [bot].
         *
         * Most sessions last twenty to forty-five minutes. Personality and the selected skill affinity influence
         * the chance of a shorter visit or a longer session. Only favorite skills can reach two hours.
         *
         * @param bot The bot whose personality affects the duration.
         * @return The selected skilling session duration.
         */
        fun getDuration(bot: Bot, skill: Int? = null): Duration = SkillingSessionDuration.sample(bot, skill)
    }

    // TODO Profit function to determine which element is the most profitable to harvest/process right now.

    /**
     * Creates a training-focused skilling script.
     *
     * Training scripts should prioritize experience gain, progression, and sensible account development over profit.
     *
     * @param bot The bot that will run the script.
     * @param level The bot's current level in this factory's skill.
     * @param zones The mutable zone list to populate with valid training areas.
     * @return A skilling script configured for training.
     */
    abstract fun getTrainingScript(
        bot: Bot,
        level: Int,
        zones: MutableList<SubZone>
    ): BotScript

    /**
     * Creates a profit-focused skilling script.
     *
     * Profit scripts should prioritize useful or valuable resources, while still respecting the bot's level and
     * available training areas.
     *
     * @param bot The bot that will run the script.
     * @param level The bot's current level in this factory's skill.
     * @param zones The mutable zone list to populate with valid profit areas.
     * @return A skilling script configured for profit.
     */
    abstract fun getProfitScript(
        bot: Bot,
        level: Int,
        zones: MutableList<SubZone>
    ): BotScript

    /**
     * Creates either a training or profit script for [bot].
     * Completed training goals return an empty script, including requests queued by another skilling script.
     *
     * @param bot The bot that will run the script.
     * @param level The bot's current level in this factory's skill.
     * @param zones The mutable zone list to populate with valid skilling areas.
     * @param training If `true`, creates a training script. Otherwise, creates a profit script.
     * @return A skilling script matching the requested mode, or an empty script if the training goal is complete.
     */
    fun getScript(bot: Bot, level: Int, zones: MutableList<SubZone>, training: Boolean): BotScript {
        val ordinary = createScript(bot, level, zones, training)
        val script = if (ordinary is VoidBotScript && (!training || BotCombatActionHandler.wantsToTrain(bot, skillId)))
            ProductionGathering.forSkill(bot, skillId, level, getDuration(bot, skillId), zones) ?: ordinary
        else ordinary
        return script.also { it.trainingGoal = if (training) skillId else null }
    }

    private fun createScript(bot: Bot, level: Int, zones: MutableList<SubZone>, training: Boolean): BotScript {
        if (training && !BotCombatActionHandler.wantsToTrain(bot, skillId)) return VoidBotScript(bot)
        if (!training && skillId == SKILL_SMITHING) {
            SmithingScriptFactory.ownedCannonballProfit(bot, level, getDuration(bot, skillId))?.let { return it }
        }
        if (skillId == SKILL_SMITHING) {
            val duration = getDuration(bot, skillId)
            return BotProductionPlanner.selectSmithing(bot, level, training, duration, allowBlastFurnace = true)
                ?: VoidBotScript(bot)
        }
        if (skillId in setOf(SKILL_AGILITY, SKILL_FIREMAKING, SKILL_CRAFTING)) {
            BlastFurnaceBotScript.select(bot, skillId, getDuration(bot, skillId).inWholeMilliseconds)?.let { return it }
        }
        if (skillId in setOf(SKILL_CRAFTING, SKILL_FLETCHING, SKILL_HERBLORE, SKILL_COOKING)) {
            if (skillId == SKILL_CRAFTING && training) {
                CraftingScriptFactory.getOrbTrainingScript(bot, level, getDuration(bot, skillId))?.let { return it }
                StarterLeatherBotScript.select(bot, level, getDuration(bot, skillId))?.let { return it }
            }
            if (skillId == SKILL_COOKING && !training)
                CookingScriptFactory.getOwnedMillingScript(bot)?.let { return it }
            val duration = getDuration(bot, skillId)
            return BotProductionPlanner.select(bot, skillId, level, training, duration)
                ?: if (skillId == SKILL_FLETCHING && training)
                    BotProductionPlanner.collectTrainingLogs(bot, skillId, level, duration) ?: VoidBotScript(bot)
                else if (skillId == SKILL_HERBLORE && training)
                    HerbloreScriptFactory.getTrainingScript(bot, level, zones)
                else VoidBotScript(bot)
        }
        return if (training) {
            getTrainingScript(bot, level, zones)
        } else {
            getProfitScript(bot, level, zones)
        }
    }

    /**
     * Returns the activities that are available at the supplied level.
     *
     * Each option is checked with [levelFunc]. Options with a required level higher than [level] are removed, and the
     * remaining options are returned sorted from highest requirement to lowest requirement.
     *
     * @param E The activity type being filtered.
     * @param level The current level used to unlock activities.
     * @param levelFunc Returns the level required for an activity.
     * @param options The full collection of possible activities.
     *
     * @return The activities available at [level], sorted by requirement.
     */
    protected fun <E> getActivities(level: Int, levelFunc: (E) -> Int, options: Collection<E>): List<E> {
        val optionsMutable = ArrayList<E>(options)
        optionsMutable.removeIf { levelFunc(it) > level }
        optionsMutable.sortByDescending { levelFunc(it) }
        return optionsMutable
    }

    /**
     * Selects an available activity using the bot's personality.
     *
     * Activities are first filtered by [level] through [getActivities]. Dextrous or intelligent bots prefer the best
     * available activity, dumb bots may pick a worse or random activity, and average bots pick randomly.
     *
     * @param E The activity type being selected.
     * @param bot The bot whose personality influences the selection.
     * @param level The current level used to unlock activities.
     * @param levelFunc Returns the level required for an activity.
     * @param options The full collection of possible activities.
     *
     * @return The selected activity, or `null` if no activity is available.
     */
    protected fun <E> getBestActivity(bot: Bot, level: Int, levelFunc: (E) -> Int, options: Collection<E>): E? {
        val activities = ArrayList<BotSkillingActivity<E>>()
        for (option in options) {
            activities.add(BotSkillingActivity(tokens = setOf(option)))
        }
        val selected = getBestSkillingActivity(bot, level, levelFunc, activities) ?: return null
        return selected.tokens.single()
    }

    /**
     * Removes locked tokens and empty activities without separating resources from their locations.
     */
    protected fun <T> getSkillingActivities(
        level: Int,
        levelFunc: (T) -> Int,
        options: Collection<BotSkillingActivity<T>>
    ): List<BotSkillingActivity<T>> {
        val activities = ArrayList<BotSkillingActivity<T>>()
        for (activity in options) {
            val tokens = linkedSetOf<T>()
            for (token in activity.tokens) {
                if (levelFunc(token) <= level) {
                    tokens.add(token)
                }
            }
            if (tokens.isNotEmpty()) {
                activities.add(activity.copy(tokens = tokens))
            }
        }
        activities.sortByDescending { it.tokens.maxOf(levelFunc) }
        return activities
    }

    /**
     * Applies the existing best/worst/random personality choice to complete resource-and-location groups. Activities
     * whose every zone is near the bot's recent escape from an attacker, is one it stays away from after dying there,
     * or recently had its [resource] taken by others are left out while others remain, so the bot isn't sent straight
     * back to them. Work no one else can use up has no resource and is never skipped as packed.
     */
    protected fun <T> getBestSkillingActivity(
        bot: Bot,
        level: Int,
        levelFunc: (T) -> Int,
        options: Collection<BotSkillingActivity<T>>,
        resource: Resource? = null
    ): BotSkillingActivity<T>? {
        val available = getSkillingActivities(level, levelFunc, options)
        val escape = bot.recentEscape
        val activities = available.filterNot { activity ->
            activity.zones.isNotEmpty() && activity.zones.all {
                escape?.avoids(it) == true || bot.findsDangerous(it) || bot.findsPacked(it, resource)
            }
        }.ifEmpty { available }
        return selectRankedActivity(bot, activities)
    }

    /**
     * Applies the ordinary personality choice to options already ranked from best to worst for the activity's goal.
     * Level-based callers retain their existing ordering; other factories may rank actual experience or profit.
     * Dextrous or intelligent bots take the best option, dumb bots sometimes choose the worst, and other choices
     * retain the existing random variation. Empty lists have no available activity.
     *
     * @param bot The bot whose intelligence and dexterity influence the choice.
     * @param activities Eligible options ordered from best to worst.
     * @return The chosen option, or `null` when no eligible option exists.
     */
    protected fun <T> selectRankedActivity(bot: Bot, activities: List<T>): T? {
        if (bot.personality.isDextrous || bot.personality.isIntelligent) {
            return activities.firstOrNull()
        } else if (bot.personality.isDumb) {
            return if (randBoolean()) activities.lastOrNull() else activities.randomOrNull()
        } else {
            return activities.randomOrNull()
        }
    }
}
