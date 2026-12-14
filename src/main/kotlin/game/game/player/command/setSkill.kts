package game.player.command.setSkill

import api.predef.*
import api.predef.ext.contains
import game.player.command.CommandInput
import game.player.command.SkillLevels
import game.player.command.StaffTools
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.AbstractOverlaySet
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.mob.overlay.StandardInterface

/**
 * An [NumberInputInterface] used to enter the desired level.
 */
class SetLevelInput(private val skillId: Int) : NumberInput() {

    override fun input(plr: Player, level: Int) {
        if (level < SkillLevels.MIN_LEVEL || level > SkillLevels.MAX_LEVEL) {
            plr.sendMessage("Level must be above or equal to 1 and below or equal to 99.")
        } else {
            SkillLevels.set(plr, skillId, level)
            plr.sendMessage("You set your ${Skill.getName(skillId)} level to $level.")
        }
    }
}

/**
 * A [StandardInterface] used to set skill levels.
 */
class SetLevelInterface : StandardInterface(2808) {
    override fun onOpen(player: Player) {
        player.sendText("Choose the stat to set!", 2810)
    }

    override fun onClose(player: Player) {
        // Return interface to original state.
        player.sendText("Choose the stat you wish to be advanced!", 2810)
    }
}

/**
 * A mapping of buttons to skill identifiers.
 */
val buttonToSkill = mapOf(
        2812 to SKILL_ATTACK,
        2816 to SKILL_DEFENCE,
        2813 to SKILL_STRENGTH,
        2817 to SKILL_HITPOINTS,
        2814 to SKILL_RANGED,
        2818 to SKILL_PRAYER,
        2815 to SKILL_MAGIC,
        2827 to SKILL_COOKING,
        2829 to SKILL_WOODCUTTING,
        2830 to SKILL_FLETCHING,
        2826 to SKILL_FISHING,
        2828 to SKILL_FIREMAKING,
        2822 to SKILL_CRAFTING,
        2825 to SKILL_SMITHING,
        2824 to SKILL_MINING,
        2820 to SKILL_HERBLORE,
        2819 to SKILL_AGILITY,
        2821 to SKILL_THIEVING,
        12034 to SKILL_SLAYER,
        13914 to SKILL_FARMING,
        2823 to SKILL_RUNECRAFTING
)

/**
 * Opens the input interface for choosing what level to set to, or closes the interface.
 */
fun buttonClick(id: Int, overlays: AbstractOverlaySet) {
    when (id) {
        2831 -> overlays.closeWindows()
        else -> {
            val skill = buttonToSkill[id]
            if (skill != null) {
                overlays.open(SetLevelInput(skill))
            }
        }
    }
}

/**
 * A command that sets skill levels.
 */
cmd("set_skill", RIGHTS_DEV) { plr.overlays.open(SetLevelInterface()) }

/**
 * A command that sets a skill to a level, such as `::setlevel woodcutting 34`. The skill can be its name, a short name
 * such as `wc`, its id, or `all` for every skill. A player name at the end sets that player's level instead of yours.
 */
cmd("setlevel", RIGHTS_ADMIN) {
    val parts = args.filter { it.isNotBlank() }
    if (parts.size < 2) {
        plr.sendMessage("Usage: ::setlevel <skill|all> <level> [player]")
        return@cmd
    }
    val all = parts[0] == "all"
    val skillId = if (all) null else SkillLevels.find(parts[0])
    val level = parts[1].toIntOrNull()
    if (!all && skillId == null) {
        plr.sendMessage("There is no skill named '${parts[0]}'.")
        return@cmd
    }
    if (level == null || level !in SkillLevels.MIN_LEVEL..SkillLevels.MAX_LEVEL) {
        plr.sendMessage("The level must be a number from ${SkillLevels.MIN_LEVEL} to ${SkillLevels.MAX_LEVEL}.")
        return@cmd
    }
    val name = parts.drop(2).joinToString(" ")
    val target = if (name.isEmpty()) plr else CommandInput.online(plr, name) ?: return@cmd
    if (target != plr && !StaffTools.outranks(plr.rights, target.rights)) {
        plr.sendMessage("You can't change the levels of ${target.username}.")
        return@cmd
    }
    val skills = if (all) Skill.IDS else listOf(skillId!!)
    skills.forEach { SkillLevels.set(target, it, level) }
    val yours = if (all) "all your skills" else "your ${Skill.getName(skillId!!)}"
    val theirs = if (all) "all skills of ${target.username}" else "the ${Skill.getName(skillId!!)} of ${target.username}"
    if (target == plr) {
        plr.sendMessage("You set $yours to level $level.")
    } else {
        plr.sendMessage("You set $theirs to level $level.")
        target.sendMessage("${plr.username} set $yours to level $level.")
    }
}

/**
 * Listens for button clicks on the [SetLevelInterface].
 */
on(ButtonClickEvent::class)
    .filter { plr.rights >= RIGHTS_DEV && SetLevelInterface::class in plr.overlays }
    .then { buttonClick(id, plr.overlays) }
