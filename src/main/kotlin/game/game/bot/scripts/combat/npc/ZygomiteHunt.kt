package game.bot.scripts.combat.npc

import api.bot.Suspendable.waitFor
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.combat.npcHooks.zygomite.Zygomites
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.interact.InteractionPolicy
import kotlin.time.Duration.Companion.seconds

/**
 * How a bot hunts zygomites: it picks the fungi to wake them and finishes them off with a fungicide spray, which it
 * refills on the spot.
 *
 * @property bot The bot on the hunt.
 * @property assignment The task it hunts for.
 * @author lare96
 */
internal class ZygomiteHunt(private val bot: Bot, private val assignment: SlayerAssignment) : SlayerHunt {

    companion object {

        /**
         * Whether [npc] is a zygomite with so little health left that only the spray finishes it.
         */
        fun isWeakened(npc: Npc): Boolean =
            npc.id in Zygomites.FORMS.values && npc.health <= Zygomites.FINISH_HEALTH

        /**
         * Whether the bot picks or sprays [npc] next, instead of attacking it.
         */
        fun needsTool(npc: Npc): Boolean = npc.id in Zygomites.FORMS || isWeakened(npc)
    }

    private val handler = bot.actionHandler

    override val outOfTools: String get() = "the fungicide spray is empty"

    /**
     * Takes a spray, and a refill for every ten kills up to three.
     */
    override suspend fun collectTools(): Boolean {
        if (Zygomites.carriedSpray(bot) == null && !bot.inventory.contains(Zygomites.EMPTY_SPRAY)) {
            val spray = (Zygomites.FULL_SPRAY..Zygomites.EMPTY_SPRAY).firstOrNull { bot.bank.contains(it) }
                ?: return false
            if (!handler.banking.withdraw(Item(spray)) || !bot.inventory.contains(spray)) return false
        }
        val refills = minOf(3, ((assignment.remaining ?: 10) + 9) / 10, bot.itemTracker.count(Zygomites.FUNGICIDE))
        val missing = refills - bot.inventory.computeAmountForId(Zygomites.FUNGICIDE)
        if (missing > 0 && !handler.banking.withdraw(Item(Zygomites.FUNGICIDE, missing))) return false
        return toolsCarried() ||
            bot.inventory.contains(Zygomites.EMPTY_SPRAY) && bot.inventory.contains(Zygomites.FUNGICIDE)
    }

    override suspend fun readyTools(): Boolean {
        if (toolsCarried()) return true
        if (!bot.inventory.contains(Zygomites.EMPTY_SPRAY) || !bot.inventory.contains(Zygomites.FUNGICIDE) ||
            !handler.inventory.useItem(Zygomites.FUNGICIDE).onItem(Zygomites.EMPTY_SPRAY)) return false
        return waitFor(3.seconds) { toolsCarried() }
    }

    override fun toolsCarried(): Boolean = Zygomites.carriedSpray(bot) != null

    override fun canWake(npc: Npc): Boolean = npc.id in Zygomites.FORMS

    /**
     * Picks [target] if it's dormant, or sprays it if it's weakened, and waits for that to work.
     *
     * @param canAct Whether the bot may still go for [target].
     * @return Whether it worked. A picked zygomite has to go for this bot.
     */
    suspend fun useTool(target: Npc, canAct: () -> Boolean): Boolean {
        val id = target.id
        val awake = Zygomites.FORMS[id]
        val life = target.spawnCount
        val allowed = {
            canAct() && target.spawnCount == life &&
                (target.id == id || awake != null && target.id == awake && target.combat.target === bot)
        }
        if (target.combat.isExecutionPending) return true
        if (!handler.interactions.approach(target, InteractionPolicy.STANDARD_SIZE, canContinue = allowed) ||
            !allowed()) return false
        if (awake != null && target.id == awake) return true
        val sent = if (awake != null) {
            handler.interactions.interact(1, target, InteractionPolicy.STANDARD_SIZE, allowed)
        } else {
            val spray = Zygomites.carriedSpray(bot) ?: return false
            val index = bot.inventory.computeIndexForId(spray)
            if (!allowed() || index < 0) return false
            bot.output.useItemOnNpc(index, spray, target)
            true
        }
        val completed = sent && waitFor(6.seconds) {
            !assignment.isActive() || target.spawnCount != life || !target.isAlive ||
                (awake != null && target.id == awake) || target.combat.isExecutionPending
        }
        return completed && assignment.isActive() && target.spawnCount == life &&
            (awake == null || target.id == awake && target.combat.target === bot)
    }
}
