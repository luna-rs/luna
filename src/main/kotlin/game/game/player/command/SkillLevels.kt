package game.player.command

import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.net.msg.out.SkillUpdateMessageWriter

/**
 * Finds skills by name and sets a player's skill levels for the level commands.
 *
 * @author cbartram
 */
object SkillLevels {

    /**
     * The lowest level a skill can be set to.
     */
    const val MIN_LEVEL = 1

    /**
     * The highest level a skill can be set to.
     */
    const val MAX_LEVEL = 99

    /**
     * Every skill name in lower case, mapped to its id.
     */
    private val NAMES = Skill.NAMES.withIndex().associate { (id, name) -> name.lowercase() to id }

    /**
     * Short names accepted beside the full skill names.
     */
    private val SHORT_NAMES = mapOf(
        "att" to Skill.ATTACK,
        "def" to Skill.DEFENCE,
        "defense" to Skill.DEFENCE,
        "str" to Skill.STRENGTH,
        "hp" to Skill.HITPOINTS,
        "hits" to Skill.HITPOINTS,
        "range" to Skill.RANGED,
        "ranging" to Skill.RANGED,
        "pray" to Skill.PRAYER,
        "mage" to Skill.MAGIC,
        "cook" to Skill.COOKING,
        "wc" to Skill.WOODCUTTING,
        "fletch" to Skill.FLETCHING,
        "fish" to Skill.FISHING,
        "fm" to Skill.FIREMAKING,
        "craft" to Skill.CRAFTING,
        "smith" to Skill.SMITHING,
        "mine" to Skill.MINING,
        "herb" to Skill.HERBLORE,
        "agil" to Skill.AGILITY,
        "thief" to Skill.THIEVING,
        "thieve" to Skill.THIEVING,
        "slay" to Skill.SLAYER,
        "farm" to Skill.FARMING,
        "rc" to Skill.RUNECRAFTING,
        "runecraft" to Skill.RUNECRAFTING
    )

    /**
     * Returns the skill id for [input], which may be a skill name, a short name such as `wc`, or a skill id. Case and
     * surrounding spaces are ignored. Returns `null` when no skill matches.
     */
    fun find(input: String): Int? {
        val key = input.trim().lowercase()
        return NAMES[key] ?: SHORT_NAMES[key] ?: key.toIntOrNull()?.takeIf { it in Skill.IDS }
    }

    /**
     * Sets skill [skillId] of [plr] to [level], as both the static level and the current level, and sends it to the
     * client. Skill events are off while the values change, so no level up interface, jingle or bot reaction fires.
     * Turning them back on recomputes the combat level.
     *
     * @throws IllegalArgumentException If [level] is outside [MIN_LEVEL] to [MAX_LEVEL].
     */
    fun set(plr: Player, skillId: Int, level: Int) {
        require(level in MIN_LEVEL..MAX_LEVEL) { "level [$level] must be within $MIN_LEVEL..$MAX_LEVEL." }
        val skill = plr.skill(skillId)
        plr.skills.isFiringEvents = false
        try {
            skill.experience = SkillSet.experienceForLevel(level).toDouble()
            skill.level = level
        } finally {
            plr.skills.isFiringEvents = true
        }
        plr.queue(SkillUpdateMessageWriter(skillId))
    }
}
