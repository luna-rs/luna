package game.bot.scripts.combat.npc

import api.bot.zone.SubZone
import game.combat.npcHooks.wallBeast.WallBeasts
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * What a bot does differently to hunt one kind of Slayer monster, beyond the gear and items in [SlayerKit]: a tool to
 * refill, or a monster to bring out before it can be fought. A combat session asks the hunt of its task, so that it
 * needn't know each monster.
 *
 * @author lare96
 */
internal interface SlayerHunt {

    companion object {

        /**
         * The hunt for [assignment], or `null` when its monster is fought like any other.
         */
        fun of(bot: Bot, assignment: SlayerAssignment): SlayerHunt? = when {
            assignment.task == SlayerTaskType.ZYGOMITE -> ZygomiteHunt(bot, assignment)
            assignment.task == SlayerTaskType.WALL_BEAST -> WallBeastHunt(bot)
            assignment.monster == SlayerTaskType.MOGRE -> MogreHunt(bot, assignment)
            else -> null
        }

        /**
         * Whether the bot has to stand next to [npc] for what it does next, even when it fights from a distance: to
         * finish it off with an item, to wake it, or because it can't be reached any other way.
         */
        fun needsReach(npc: Npc?): Boolean = npc != null && (npc.id == 1611 || ZygomiteHunt.needsTool(npc) ||
            npc.id == WallBeasts.DORMANT || npc.id == WallBeasts.ACTIVE || npc.id in 2803..2808 && npc.health <= 4)
    }

    /**
     * Why the bot goes back to the bank when its tools run out, for its log.
     */
    val outOfTools: String get() = "out of Slayer tools"

    /**
     * Takes the hunt's tools out of the open bank.
     *
     * @return Whether the bot has what it needs.
     */
    suspend fun collectTools(): Boolean = true

    /**
     * Gets the tools the bot carries ready to use.
     *
     * @return Whether they are ready.
     */
    suspend fun readyTools(): Boolean = true

    /**
     * Whether the bot carries the tools, ready to use.
     */
    fun toolsCarried(): Boolean = true

    /**
     * Whether the bot can fight on without [item], one of the items its task needs.
     */
    fun canSpare(item: Int): Boolean = false

    /**
     * Brings a monster out to fight, if the hunt has to.
     *
     * @param zone The camp the bot is in.
     * @param canAct Whether the bot may go on.
     * @return `false` if it's out of what that takes.
     */
    suspend fun lure(zone: SubZone?, canAct: () -> Boolean): Boolean = true

    /**
     * Whether [npc] is a monster that the bot wakes itself. It can't be attacked before that.
     */
    fun canWake(npc: Npc): Boolean = false

    /**
     * Whether the bot may attack [npc], beyond the rules of any camp.
     */
    fun canAttack(npc: Npc): Boolean = true
}
