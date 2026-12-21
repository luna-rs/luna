package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.persistence.PlayerData

/**
 * One bot's skills and condition at one moment. Immutable, so any thread may read it.
 *
 * As JSON:
 * ```
 * {"combatLevel": 58, "hitpoints": 31, "maximumHitpoints": 50, "prayerPoints": 12, "maximumPrayerPoints": 43,
 *  "runEnergy": 76, "specialEnergy": 100, "poisoned": true, "poisonDamage": 9,
 *  "skills": [{"name": "Attack", "level": 60, "currentLevel": 65, "experience": 273742}]}
 * ```
 *
 * @property hitpoints The hitpoints the bot has left. Above [maximumHitpoints] while boosted.
 * @property prayerPoints The prayer points the bot has left.
 * @property runEnergy How much run energy is left, from 0 to 100, rounded down as the game shows it.
 * @property specialEnergy How much special attack energy is left, from 0 to 100.
 * @property poisonDamage The damage the poison still deals if nothing cures it, 0 when the bot is not poisoned.
 * @property skills Every skill in the game's own order, starting with Attack.
 * @author cbartram
 */
data class BotStatsSnapshot(val combatLevel: Int,
                            val hitpoints: Int,
                            val maximumHitpoints: Int,
                            val prayerPoints: Int,
                            val maximumPrayerPoints: Int,
                            val runEnergy: Int,
                            val specialEnergy: Int,
                            val poisoned: Boolean,
                            val poisonDamage: Int,
                            val skills: List<SkillSnapshot>) {
    companion object {

        /**
         * Copies the stats of [bot]. Game thread only.
         */
        fun of(bot: Bot): BotStatsSnapshot {
            val hitpoints = bot.skills.getSkill(Skill.HITPOINTS)
            val prayer = bot.skills.getSkill(Skill.PRAYER)
            return BotStatsSnapshot(
                combatLevel = bot.combatLevel,
                hitpoints = hitpoints.level,
                maximumHitpoints = hitpoints.staticLevel,
                prayerPoints = prayer.level,
                maximumPrayerPoints = prayer.staticLevel,
                runEnergy = bot.runEnergy.toInt(),
                specialEnergy = bot.combat.specialBar.energy,
                poisoned = bot.status.isPoisoned(),
                poisonDamage = bot.status.poisonDamageLeft(),
                skills = ImmutableList.copyOf(bot.skills.map {
                    SkillSnapshot(it.name, it.staticLevel, it.level, it.experience.toInt())
                }))
        }

        /**
         * Copies the stats of a save, whose real levels are those of [skills]. Safe to call from any thread.
         */
        internal fun of(data: PlayerData, skills: SkillSet): BotStatsSnapshot {
            fun left(id: Int) = data.skills[id].level
            return BotStatsSnapshot(
                combatLevel = skills.combatLevel,
                hitpoints = left(Skill.HITPOINTS),
                maximumHitpoints = skills.getSkill(Skill.HITPOINTS).staticLevel,
                prayerPoints = left(Skill.PRAYER),
                maximumPrayerPoints = skills.getSkill(Skill.PRAYER).staticLevel,
                runEnergy = data.runEnergy.toInt(),
                specialEnergy = data.specialAttackEnergy,
                poisoned = data.poisonSeverity > 0,
                poisonDamage = 0,
                skills = ImmutableList.copyOf(skills.mapIndexed { id, skill ->
                    SkillSnapshot(skill.name, skill.staticLevel, left(id), skill.experience.toInt())
                }))
        }
    }
}

/**
 * One skill in a [BotStatsSnapshot].
 *
 * @property level The level the experience gives, without boosts or drains.
 * @property currentLevel The level the bot has now, which a boost raises and a drain lowers.
 * @author cbartram
 */
data class SkillSnapshot(val name: String, val level: Int, val currentLevel: Int, val experience: Int)
