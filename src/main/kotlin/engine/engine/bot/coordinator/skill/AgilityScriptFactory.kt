package engine.bot.coordinator.skill

import api.bot.script.BotScript
import api.bot.script.VoidBotScript
import api.bot.script.findsDangerous
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import engine.bot.economy.BotProductionMetrics.recordAgility
import engine.bot.economy.BotProductionMetrics.AgilityStage
import api.predef.*
import game.bot.scripts.skills.AgilityBotCourse
import game.bot.scripts.skills.AgilityBotScript
import game.bot.scripts.skills.AgilityCoursePerformance
import game.bot.scripts.skills.SkullballBotScript
import game.bot.scripts.skills.RoguesDenBotScript
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Selects supported native Agility courses through the normal skilling coordinator.
 *
 * Obstacle courses, Yanille room crossings, Skullball and Rogues' Den favour sustainable training experience.
 * Owned admission equipment and survivable fall damage are checked before selection. Profit visits consider
 * the Pyramid's ordinary artefact sale and the maze's native safe rewards.
 *
 * @author lare96
 */
object AgilityScriptFactory : SkillingScriptFactory(SKILL_AGILITY) {
    override fun getTrainingScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript {
        val sampled = getDuration(bot, skillId)
        val duration = if (AgilityCoursePerformance.overdue(bot)) maxOf(sampled, 20.minutes) else sampled
        return chooseCourse(bot, level, zones, duration)
    }

    internal fun chooseCourse(bot: Bot, level: Int, zones: MutableList<SubZone>, duration: Duration,
                              allowSkullball: Boolean = true): BotScript {
        val options = ArrayList<BotSkillingActivity<Pair<Double, BotScript>>>()
        AgilityBotCourse.entries.filter { it.minimumLevel <= level && AgilityBotScript.canTrain(bot, it) &&
            it.zone.entryBlocker(bot) == null }.forEach {
            options += BotSkillingActivity(setOf(AgilityCoursePerformance.estimate(bot, it) to
                AgilityBotScript(bot, it, duration)), setOf(it.zone))
        }
        if (allowSkullball && SkullballBotScript.eligible(bot)) options += BotSkillingActivity(
            setOf(AgilityCoursePerformance.skullball(bot) to SkullballBotScript(bot, duration)),
            setOf(SubZone.WEREWOLF_SKULLBALL))
        if (RoguesDenBotScript.eligible(bot)) {
            // Maze duration and spent skill points depend on the actual route. Keep it available for variety
            // and promotion after this account has completed or attempted a native maze visit.
            val knownRate = AgilityCoursePerformance.measured(bot, SubZone.ROGUES_DEN_MAZE)
                ?: options.minOfOrNull { it.tokens.single().first } ?: 0.0
            options += BotSkillingActivity(setOf(knownRate to RoguesDenBotScript(bot, duration.coerceAtLeast(20.minutes))),
                setOf(SubZone.ROGUES_DEN_MAZE))
        }
        val escape = bot.recentEscape
        val ranked = options.filter { activity -> activity.zones.none {
            bot.findsDangerous(it) || escape?.avoids(it) == true
        } }.sortedByDescending { it.tokens.single().first }
        val available = ranked.filter { option -> option.zones.none { AgilityCoursePerformance.coolingDown(bot, it) } }
        val activity = selectRankedActivity(bot, available)
        if (activity == null) {
            recordAgility(AgilityStage.NO_SAFE_COURSE)
            AgilityCoursePerformance.defer(bot)
            return VoidBotScript(bot)
        }
        if (ranked.firstOrNull() !in available) recordAgility(AgilityStage.FALLBACK)
        recordAgility(AgilityStage.SELECTED)
        zones.addAll(activity.zones)
        return activity.tokens.single().second
    }

    override fun getProfitScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript {
        if (RoguesDenBotScript.eligible(bot) && rand(0.25)) {
            zones += SubZone.ROGUES_DEN_MAZE
            return RoguesDenBotScript(bot, getDuration(bot, skillId).coerceAtLeast(20.minutes))
        }
        val pyramid = AgilityBotCourse.AGILITY_PYRAMID
        if (level >= pyramid.course.level && AgilityBotScript.canTrain(bot, pyramid)) {
            zones += pyramid.zone
            return AgilityBotScript(bot, pyramid, getDuration(bot, skillId))
        }
        return VoidBotScript(bot)
    }
}
