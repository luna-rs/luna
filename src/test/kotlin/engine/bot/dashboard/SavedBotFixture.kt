package engine.bot.dashboard

import io.luna.game.model.Position
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.persistence.PlayerData
import java.time.Duration
import java.time.Instant

/**
 * The save of a bot that owns nothing and knows nobody.
 *
 * @param levels The levels by the id of the skill. The others are those of a new bot.
 */
internal fun savedBot(username: String, levels: Map<Int, Int> = emptyMap()): PlayerData {
    val skills = SkillSet(null).also { it.isFiringEvents = false }
    levels.forEach { (id, level) -> skills.getSkill(id).experience = SkillSet.experienceForLevel(level).toDouble() }
    return PlayerData(username).also {
        it.position = Position(3222, 3218, 0)
        it.personality = BotPersonality.DEFAULT
        it.skills = skills.toArray()
        it.inventory = emptyList()
        it.equipment = emptyList()
        it.bank = emptyList()
        it.scripts = emptyList()
        it.timePlayed = Duration.ofHours(3)
        it.logoutTime = Instant.parse("2026-12-18T11:00:00Z")
    }
}

/**
 * A bot of the index that is offline.
 */
internal fun indexed(username: String, levels: List<Int> = List(21) { 1 }, combatLevel: Int = 3, wealth: Long = 0,
                     personality: String = "NONE", ties: List<BotTie> = emptyList()) =
    IndexedBot(username, personality, combatLevel, levels, wealth, 0, ties, null)
