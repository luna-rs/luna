package game.bot.scripts.combat.npc

import api.bot.Suspendable.waitFor
import api.bot.webwalk.plan.BankAccess
import game.combat.npcHooks.wallBeast.WallBeasts
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlin.time.Duration.Companion.seconds

/**
 * How a bot hunts wall beasts: it steps in front of a hole, waits for the arm to come out and attacks it from there.
 *
 * @property bot The bot on the hunt.
 * @author lare96
 */
internal class WallBeastHunt(private val bot: Bot) : SlayerHunt {

    override fun canWake(npc: Npc): Boolean = npc.id == WallBeasts.DORMANT

    /**
     * Draws out the wall beast in [target]'s hole and attacks it.
     *
     * @param canAct Whether the bot may go on.
     * @return Whether the attack started.
     */
    suspend fun fight(target: Npc, canAct: () -> Boolean): Boolean {
        val handler = bot.actionHandler
        val front = WallBeasts.FRONTS.entries.firstOrNull { it.value == target.basePosition }?.key ?: return false
        val life = target.spawnCount
        if (bot.position != front && !handler.webWalkTo(front, bank = BankAccess.NONE)) return false
        if (bot.position != front || !canAct()) return false
        if (!waitFor(5.seconds) { target.spawnCount != life || !target.isAlive ||
                target.id == WallBeasts.ACTIVE && WallBeasts.permitsFight(bot, target) }) return false
        return target.spawnCount == life && target.isAlive &&
            handler.interactions.interact(3, target, InteractionPolicy.STANDARD_SIZE) {
                canAct() && bot.position == front && target.spawnCount == life && WallBeasts.permitsFight(bot, target)
            }
    }
}
