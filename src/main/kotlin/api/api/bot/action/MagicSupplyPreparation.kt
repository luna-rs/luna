package api.bot.action

import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotCashBudget
import io.luna.game.model.def.CombatSpellDefinition
import api.bot.action.trading.BotTrainingSupplies
import api.predef.SKILL_MAGIC
import engine.bot.coordinator.skill.SkillingCoordinator.Companion.profitMode
import api.predef.ext.totalItemAmount
import io.luna.game.model.item.Item
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * Obtains small Magic supply baskets through owned stock, the Item Market, ordinary traders and NPC shops.
 * A single deadline survives shopping children and repeated initialization; partial purchases remain owned.
 *
 * @author lare96
 */
internal class MagicSupplyPreparation(private val bot: Bot) {
    var deadline = 0L
    var interruptedAt = 0L
    private var quotedTick = -1L
    private val quotes = HashMap<Int, BotSupplySources.Quote?>()

    /**
     * Estimates complete casts that can be funded from physical stock and current quoted supplies.
     * Each rune type shares the same purse, so surplus elemental runes cannot hide a missing catalyst.
     */
    fun affordableCasts(spell: CombatSpellDefinition, weapon: Int?, desired: Int = 100): Int {
        if (quotedTick != bot.world.currentTick) {
            quotedTick = bot.world.currentTick
            quotes.clear()
        }
        val costs = CombatLoadout.runeCosts(spell, weapon)
        val owned = costs.mapValues { (id, _) -> bot.totalItemAmount(id).toLong() }
        val budget = BotCashBudget.optionalCoins(bot)
        fun affordable(casts: Int): Boolean {
            var remaining = budget
            for ((id, amount) in costs) {
                val missing = (amount.toLong() * casts - owned.getValue(id)).coerceAtLeast(0L)
                if (missing == 0L) continue
                if (id !in quotes) quotes[id] = BotSupplySources.reachableQuote(bot, id, 100)
                val quote = quotes[id] ?: return false
                if (quote.quantity < missing || quote.maximumUnitPrice > remaining / missing) return false
                remaining -= quote.maximumUnitPrice * missing
            }
            return true
        }
        var low = 0
        var high = desired
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (affordable(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /**
     * Requests the desired batch while accepting a smaller usable minimum after a bounded purchase attempt.
     * Existing stock is counted across containers, and every purchase retains the shared acquisition checks.
     */
    suspend fun obtain(targets: Map<Int, Int>, minimum: Map<Int, Int> = targets,
                       replenish: Boolean = false): Boolean {
        require(targets.values.all { it > 0 } && minimum.all { (id, amount) ->
            amount > 0 && amount <= (targets[id] ?: 0)
        })
        fun ready() = minimum.all { (id, amount) -> bot.totalItemAmount(id) >= amount }
        fun stocked() = targets.all { (id, amount) -> bot.totalItemAmount(id) >= amount }
        val gear = targets.keys.filter { EquipmentDefinition.ALL.get(it).isPresent }.toSet()
        val supplies = targets.map { (id, amount) -> Item(id, amount) }
        if (!bot.profitMode) BotTrainingSupplies.remember(bot, SKILL_MAGIC, supplies, gear)
        BotTradeIntentions.recordSupplies(bot, supplies, tools = gear)
        if (ready() && (!replenish || stocked())) {
            deadline = 0L
            interruptedAt = 0L
            return true
        }
        val now = System.currentTimeMillis()
        if (interruptedAt != 0L) {
            deadline = now + (deadline - interruptedAt).coerceAtLeast(0L)
            interruptedAt = 0L
        }
        if (deadline == 0L) deadline = now + 600_000L
        if (now >= deadline) return ready().also { if (it) deadline = 0L }
        try {
            withTimeoutOrNull(deadline - now) {
                do {
                    val position = bot.position
                    val stock = targets.mapValues { (id, _) -> bot.totalItemAmount(id) }
                    bot.actionHandler.shop.obtainWantedItems(targets)
                    // The shared attempt can time out during a long shop journey. Continue only if it made progress.
                    val progressed = bot.position != position || stock.any { (id, amount) ->
                        bot.totalItemAmount(id) > amount
                    }
                } while (!(if (replenish) stocked() else ready()) && progressed)
            }
        } finally {
            // Shopping children cancel the parent's coroutine. Their travel must not consume its purchase budget.
            if (!coroutineContext.isActive) interruptedAt = System.currentTimeMillis()
        }
        return ready().also { if (it) deadline = 0L }
    }
}
