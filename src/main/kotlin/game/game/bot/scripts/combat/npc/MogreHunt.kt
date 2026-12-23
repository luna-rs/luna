package game.bot.scripts.combat.npc

import api.bot.Suspendable.waitFor
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.predef.*
import game.combat.npcHooks.mogre.Mogres
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration.Companion.seconds

/**
 * How a bot hunts mogres: it throws a fishing explosive into a pool to bring one out, and fights only its own.
 *
 * @property bot The bot on the hunt.
 * @property assignment The task it hunts for.
 * @author lare96
 */
internal class MogreHunt(private val bot: Bot, private val assignment: SlayerAssignment) : SlayerHunt {

    override val outOfTools: String get() = "out of fishing explosives"

    /**
     * The last explosive may be the one that brought the mogre out.
     */
    override fun canSpare(item: Int): Boolean =
        item == Mogres.EXPLOSIVE && (Mogres.liveMogre(bot) != null || Mogres.pendingThrow(bot) != null)

    override fun canAttack(npc: Npc): Boolean = Mogres.liveMogre(bot) === npc

    override suspend fun lure(zone: SubZone?, canAct: () -> Boolean): Boolean {
        if (zone != SubZone.MUDSKIPPER_MOGRES || Mogres.liveMogre(bot) != null) return true
        if (Mogres.pendingThrow(bot) != null) {
            waitFor(10.seconds) { Mogres.pendingThrow(bot) == null }
            return true
        }
        if (!bot.inventory.contains(Mogres.EXPLOSIVE)) return false
        val throwing = -Mogres.MAX_THROW..Mogres.MAX_THROW
        for ((id, position) in Mogres.SPOTS.entries.shuffled()) {
            if (!canAct() || !assignment.isActive()) return true
            val spot = world.objects.findAll(position).filter { it.id == id }.findFirst().orElse(null) ?: continue
            val stand = throwing.flatMap { dx -> throwing.map { dy -> position.translate(dx, dy) } }.filter { tile ->
                tile in zone.area && tile.computeLongestDistance(position) in Mogres.MIN_THROW..Mogres.MAX_THROW &&
                    !world.collisionManager.isBlocked(tile, false) && world.collisionManager.raycast(tile, position)
            }.minByOrNull { bot.position.computeLongestDistance(it) } ?: continue
            if (!bot.actionHandler.webWalkTo(stand, bank = BankAccess.NONE) || bot.position != stand ||
                !canAct() || !assignment.isActive() || !Mogres.registeredSpot(bot, spot) ||
                Mogres.shoreTile(bot, position) == null) continue
            val index = bot.inventory.computeIndexForId(Mogres.EXPLOSIVE)
            if (index < 0) return true
            bot.output.useItemOnObject(index, Mogres.EXPLOSIVE, spot)
            waitFor(10.seconds) { Mogres.liveMogre(bot) != null || !assignment.isActive() ||
                !bot.inventory.contains(Mogres.EXPLOSIVE) && Mogres.pendingThrow(bot) == null }
            return true
        }
        return true
    }
}
