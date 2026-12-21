package game.bot.scripts.skills

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.zone.SubZone
import api.predef.SKILL_AGILITY
import game.skill.Skills
import game.skill.agility.AgilityCourse
import game.skill.agility.AgilityObstacle
import game.skill.agility.AgilityObstacle.*
import game.skill.agility.skullball.Skullball
import io.luna.game.model.mob.bot.Bot

/**
 * Compares native course rewards and traversal times until a bot has measured its own work there.
 * Measurements include walking between obstacles, failed attempts, recovery and in-course preparation.
 *
 * @author lare96
 */
internal object AgilityCoursePerformance {
    private var Bot.agilityCourseResults by Attr.string().persist("bot_agility_course_results")

    private data class Result(val level: Int, val xp: Double, val ticks: Long) {
        val rate: Double get() = xp / ticks
    }

    private fun results(bot: Bot): MutableMap<String, Result> =
        bot.agilityCourseResults.split(';').mapNotNull { entry ->
            val values = entry.split(',')
            if (values.size != 4) return@mapNotNull null
            val level = values[1].toIntOrNull() ?: return@mapNotNull null
            val xp = values[2].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
                ?: return@mapNotNull null
            val ticks = values[3].toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
            values[0] to Result(level, xp, ticks)
        }.toMap().toMutableMap()

    fun measured(bot: Bot, zone: SubZone): Double? = results(bot)[zone.name]?.rate

    fun estimate(bot: Bot, course: AgilityBotCourse): Double =
        measured(bot, course.zone) ?: nativeRate(course, bot.skill(SKILL_AGILITY).staticLevel)

    fun skullball(bot: Bot): Double = measured(bot, SubZone.WEREWOLF_SKULLBALL)
        ?: Skullball.FULL_XP.toDouble() / Skullball.FULL_XP_TICKS

    /**
     * Uses the successful actions in the native course handlers as the initial traversal-time floor.
     * Repeated obstacles count individually, and ordinary native fall probabilities reduce expected rewards.
     */
    internal fun nativeRate(course: AgilityBotCourse, level: Int): Double {
        var xp = 0.0
        var ticks = 0
        var completed = 1.0
        for (step in course.steps) {
            val obstacle = step.obstacle
            if (obstacle == null) continue
            val success = obstacle.failure?.let {
                Skills.successRate(it.low, it.high, level.coerceIn(1, 99)).coerceIn(0.0, 1.0)
            } ?: 1.0
            xp += obstacle.xp * success
            completed *= success
            ticks += actionTicks(obstacle)
        }
        val bonus = when (course.course) {
            AgilityCourse.WEREWOLF -> 190.0
            AgilityCourse.AGILITY_PYRAMID -> 300.0
            else -> course.course.bonus
        }
        return (xp + completed * bonus) / ticks.coerceAtLeast(1)
    }

    // Success-leg durations from the existing AgilityAction definitions, excluding approach and exit travel.
    private fun actionTicks(obstacle: AgilityObstacle): Int = when (obstacle) {
        GNOME_LOG_BALANCE -> 7
        GNOME_TREE_BRANCH -> 1
        GNOME_BALANCING_ROPE -> 6
        GNOME_OBSTACLE_PIPE, WILDERNESS_OBSTACLE_PIPE -> 9
        GNOME_OBSTACLE_NET, GNOME_TREE_BRANCH_2, GNOME_OBSTACLE_NET_2,
        BARBARIAN_OBSTACLE_NET, BARBARIAN_LADDER, YANILLE_RUBBLE_UP, YANILLE_RUBBLE_DOWN -> 2
        BARBARIAN_ROPESWING, WILDERNESS_ROPESWING, WILDERNESS_ROCKS, APE_TROPICAL_TREE,
        WEREWOLF_SKULL_SLOPE, PYRAMID_JUMP_GAP -> 4
        BARBARIAN_LOG_BALANCE -> 10
        BARBARIAN_BALANCING_LEDGE, APE_STEPPING_STONE, APE_SKULL_SLOPE,
        PYRAMID_PLANK, PYRAMID_CROSS_GAP -> 5
        BARBARIAN_CRUMBLING_WALL, APE_ROPE, PYRAMID_LOW_WALL -> 3
        WILDERNESS_STEPPING_STONE, WEREWOLF_ZIP_LINE -> 12
        WILDERNESS_LOG_BALANCE, APE_MONKEY_BARS, YANILLE_LEDGE -> 8
        APE_ZIP_VINE -> 9
        YANILLE_MONKEY_BARS -> 10
        WEREWOLF_STEPPING_STONE -> 1
        WEREWOLF_HURDLE -> 2
        WEREWOLF_PIPE, PYRAMID_LEDGE -> 7
        PYRAMID_TOP_ROCKS, YANILLE_PIPE -> 6
    }

    /**
     * Records completed or interrupted work through native XP and the world clock, excluding paused time.
     *
     * @author lare96
     */
    class Tracker(private val bot: Bot, private val zone: SubZone) {
        private var startTick: Long? = null
        private var startXp = 0.0

        fun start() {
            if (startTick != null || bot.isEventBot) return
            startTick = bot.world.currentTick
            startXp = bot.skill(SKILL_AGILITY).experience
        }

        fun finish() {
            val began = startTick ?: return
            startTick = null
            val ticks = bot.world.currentTick - began
            if (ticks <= 0L) return
            val skill = bot.skill(SKILL_AGILITY)
            val xp = (skill.experience - startXp).coerceAtLeast(0.0)
            val results = results(bot)
            val previous = results[zone.name]?.takeIf { it.level == skill.staticLevel }
            results[zone.name] = Result(skill.staticLevel, (previous?.xp ?: 0.0) + xp,
                (previous?.ticks ?: 0L) + ticks)
            bot.agilityCourseResults = results.entries.joinToString(";") { (name, result) ->
                "$name,${result.level},${result.xp},${result.ticks}"
            }
        }
    }
}
