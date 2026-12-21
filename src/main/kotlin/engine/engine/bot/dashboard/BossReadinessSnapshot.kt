package engine.bot.dashboard

import api.bot.boss.BossReadiness
import api.bot.boss.BossTarget
import com.google.common.collect.ImmutableList
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import java.time.Instant

/**
 * How many bots have the levels for each boss that bots go to, and which level keeps the others away. Gear, food and
 * other supplies are not looked at. Immutable, so any thread may read it.
 *
 * As JSON:
 * ```
 * {"time": 1797612479645, "bots": 1349, "skillers": 120,
 *  "trips": [{"boss": "Giant Mole", "group": false, "ready": 0,
 *             "floors": [{"stat": "Combat level", "level": 75, "met": 3, "missing": 1}],
 *             "closest": [{"bot": "brad_nomad", "levels": 12}]}]}
 * ```
 *
 * @property bots How many bots there are.
 * @property skillers How many of them never fight a boss, whatever their levels. They are not in any other number.
 * @author cbartram
 */
data class BossReadinessSnapshot(val time: Instant,
                                 val bots: Int,
                                 val skillers: Int,
                                 val trips: List<BossTripSnapshot>) {
    companion object {

        /**
         * How many bots are named that are not ready yet.
         */
        const val MOST_CLOSEST = 5

        fun of(bots: List<IndexedBot>, time: Instant): BossReadinessSnapshot {
            val (skillers, fighters) = bots.partition { it.personality == PersonalityTemplateType.SKILLER.name }
            return BossReadinessSnapshot(time, bots.size, skillers.size, ImmutableList.copyOf(
                BossTarget.entries.flatMap { target -> listOf(false, true).mapNotNull { trip(target, it, fighters) } }))
        }

        private fun trip(target: BossTarget, group: Boolean, bots: List<IndexedBot>): BossTripSnapshot? {
            val floors = levelFloors(target, group) ?: return null
            val short = bots.associateWith { bot -> floors.map { maxOf(0, it.level - it.of(bot)) } }
            return BossTripSnapshot(target.bossNpcNames.first(), group,
                ready = short.values.count { missing -> missing.all { it == 0 } },
                floors = ImmutableList.copyOf(floors.mapIndexed { index, floor ->
                    BossFloorSnapshot(floor.stat, floor.level,
                        met = short.values.count { it[index] == 0 },
                        missing = short.values.count { it[index] > 0 && it.sum() == it[index] })
                }),
                closest = ImmutableList.copyOf(short.map { (bot, missing) -> CloseBotSnapshot(bot.username, missing.sum()) }
                    .filter { it.levels > 0 }.sortedWith(compareBy({ it.levels }, { it.bot })).take(MOST_CLOSEST)))
        }
    }
}

/**
 * One way to fight a boss.
 *
 * @property boss The name of the boss.
 * @property group Whether the bot has others with it, which takes lower levels than going alone.
 * @property ready How many bots have every level it takes.
 * @property closest The bots that need the fewest levels more, with the closest first.
 * @author cbartram
 */
data class BossTripSnapshot(val boss: String,
                            val group: Boolean,
                            val ready: Int,
                            val floors: List<BossFloorSnapshot>,
                            val closest: List<CloseBotSnapshot>)

/**
 * The least level in one stat for a [BossTripSnapshot].
 *
 * @property met How many bots have it.
 * @property missing How many bots lack this level and no other one, so that it alone keeps them away.
 * @author cbartram
 */
data class BossFloorSnapshot(val stat: String, val level: Int, val met: Int, val missing: Int)

/**
 * A bot that is not ready for a [BossTripSnapshot].
 *
 * @property levels How many levels it lacks, in all stats together.
 * @author cbartram
 */
data class CloseBotSnapshot(val bot: String, val levels: Int)

/**
 * A level that a boss takes, and how to read it from a bot.
 */
internal class LevelFloor(val stat: String, val level: Int, val of: (IndexedBot) -> Int)

/**
 * The levels that [BossReadiness.levelsReady] asks for in the attack style that suits a bot best, or `null` if bots do
 * not go to the boss that way.
 */
internal fun levelFloors(target: BossTarget, group: Boolean): List<LevelFloor>? {
    val asked: Int? = if (group) target.groupReadiness else target.soloReadiness
    val readiness = asked ?: return null
    // Readiness is the combat level, or twice the offence and 3 if that is lower.
    val offence = maxOf(BossReadiness.offenceFloor(target, group), (readiness - 2) / 2)
    val melee = { bot: IndexedBot -> minOf(bot.levels[Skill.ATTACK], bot.levels[Skill.STRENGTH]) }
    val floors = arrayListOf(
        LevelFloor("Combat level", readiness) { it.combatLevel },
        LevelFloor("Hitpoints", BossReadiness.hitpointsFloor(target, group)) { it.levels[Skill.HITPOINTS] })
    floors += if (target in BossReadiness.MELEE_ONLY) {
        LevelFloor("Attack and Strength", offence, melee)
    } else {
        // Magic takes some levels more than the other styles, so it counts for that much less.
        val magicExtra = BossReadiness.offenceFloor(target, group, BotGearPurpose.MAGIC) -
            BossReadiness.offenceFloor(target, group)
        LevelFloor("Best attack style", offence) {
            maxOf(melee(it), it.levels[Skill.RANGED], it.levels[Skill.MAGIC] - magicExtra)
        }
    }
    floors += LevelFloor("Defence", BossReadiness.defenceFloor(target, group)) { it.levels[Skill.DEFENCE] }
    floors += LevelFloor("Prayer", BossReadiness.prayerFloor(target, group)) { it.levels[Skill.PRAYER] }
    return floors
}
