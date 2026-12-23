package game.bot.scripts.combat.npc

import api.predef.*
import game.combat.npcHooks.shades.MorttonShades
import game.combat.npcHooks.wallBeast.WallBeasts
import game.combat.npcHooks.zygomite.Zygomites
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * The Slayer task a combat session works on, if it has one, and the Slayer monster it hunts.
 *
 * The session holds on to the task the bot had when it began. A new task ends the session, even one for the same
 * monster from the same master.
 *
 * @property bot The bot in the session.
 * @property task The task the session is for, or `null` for none.
 * @property master The master who gave the task.
 * @property hunted The Slayer monster to hunt when it isn't simply the task's: one that counts towards the task but
 * takes its own level and gear, or one the bot hunts without any task.
 * @author lare96
 */
internal class SlayerAssignment(private val bot: Bot, val task: SlayerTaskType?,
                                private val master: SlayerMaster?, private val hunted: SlayerTaskType?) {

    companion object {

        /**
         * The id that a kill of [npc] counts as. Some monsters have another id while they are dormant.
         */
        fun npcId(npc: Npc): Int = Zygomites.FORMS[npc.id]
            ?: MorttonShades.FORMS[npc.id]
            ?: if (npc.id == WallBeasts.DORMANT) WallBeasts.ACTIVE else npc.id
    }

    private val active = if (task == null) null else bot.activeSlayerTask

    /**
     * The Slayer monster that decides what the bot wears and brings, or `null` for an ordinary trip.
     */
    val monster: SlayerTaskType? get() = hunted ?: task

    /**
     * Whether the bot hunts [monster] without a task for it ([SlayerKit.gear]).
     */
    val nativeRules: Boolean get() = hunted != null && task == null

    val gear: Map<Int, Int> get() = SlayerKit.gear(monster, nativeRules)

    val items: Map<Int, Int> get() = SlayerKit.items(monster, nativeRules)

    /**
     * How many kills the task still needs, or `null` without a task.
     */
    val remaining: Int? get() = active?.remaining

    /**
     * Whether the bot still has the task and the level for it. Always so without a task.
     */
    fun isActive(): Boolean = task == null ||
        (active != null && bot.activeSlayerTask === active && active.task == task &&
            active.assignee == master && active.remaining > 0 && bot.slayer.level >= task.level)

    fun isCompleted(): Boolean = active?.remaining == 0 && bot.activeSlayerTask == null

    /**
     * Whether a kill of [npc] is what the session is after. Several monsters can share a camp or a name, so the id
     * decides.
     */
    fun accepts(npc: Npc): Boolean = isActive() && (task == null || npcId(npc) in task.npcs) &&
        (hunted == null || bot.slayer.level >= hunted.level && npcId(npc) in hunted.npcs)
}
