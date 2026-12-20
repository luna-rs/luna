package api.bot.inventory

import api.bot.script.ProductionPlan
import engine.bot.economy.BotProductionMetrics
import io.luna.game.model.mob.bot.Bot

/**
 * Measures one production session's planned work: the inventory count of each recipe material and product when the
 * batch starts, then the operations completed and items converted when it is settled.
 *
 * Only the inventory counts. Each script holds its own instance, and the script decides when to capture and settle.
 * The pending batch is saved as `production_batch` by [api.bot.script.InventoryBotScript].
 *
 * @author TheLining
 */
internal class ProductionProgress {

    /**
     * The counts taken at [capture], by item id, or empty when no batch is pending.
     */
    private var pendingBatch: Map<Int, Int> = emptyMap()

    val hasPendingBatch: Boolean
        get() = pendingBatch.isNotEmpty()

    /**
     * Takes the inventory count of every material and product of the plan's current stage.
     */
    fun capture(bot: Bot, plan: ProductionPlan) {
        pendingBatch = (plan.recipe.materials.keys + plan.recipe.products.keys)
            .associateWith { bot.inventory.computeAmountForId(it) }
    }

    /**
     * Settles complete native conversions after an action finishes or before inventory ownership can change.
     * The early first-input wake in attemptProduction never counts an entire recipe batch as already completed.
     *
     * The batch is cleared before anything is recorded, so a batch is settled once. Operations are the first
     * material's loss divided by its amount per operation; [ProductionPlan.recordProduction] applies the goal's limits.
     */
    fun settle(bot: Bot, plan: ProductionPlan) {
        if (pendingBatch.isEmpty()) return
        val before = pendingBatch
        pendingBatch = emptyMap()
        val consumed = plan.recipe.materials.mapValues { (id, _) ->
            ((before[id] ?: 0) - bot.inventory.computeAmountForId(id)).coerceAtLeast(0).toLong()
        }
        val produced = plan.recipe.products.mapValues { (id, _) ->
            (bot.inventory.computeAmountForId(id) - (before[id] ?: 0)).coerceAtLeast(0).toLong()
        }
        val primary = plan.recipe.materials.entries.first()
        val operations = (consumed.getValue(primary.key) / primary.value).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val measuredOutput = (produced[plan.saleGuard?.itemId] ?: 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        plan.recordProduction(operations, measuredOutput)
        val product = plan.recipe.products.keys.firstOrNull()
        consumed.forEach { (id, amount) ->
            BotProductionMetrics.recordConversion(id, amount, if (id == primary.key) product else null,
                if (id == primary.key && product != null) produced.getValue(product) else 0L)
        }
        produced.filterKeys { it != product }.forEach { (id, amount) ->
            BotProductionMetrics.recordConversion(primary.key, 0L, id, amount)
        }
    }

    /**
     * Puts back a batch from a saved session. The save format validates it.
     */
    fun restore(batch: Map<Int, Int>) {
        pendingBatch = batch
    }

    /**
     * The pending batch, for the session's save.
     */
    fun snapshot(): Map<Int, Int> = pendingBatch
}
