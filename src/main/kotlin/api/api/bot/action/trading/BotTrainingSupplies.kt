package api.bot.action.trading

import api.bot.action.BotCombatActionHandler
import api.bot.isRealBot
import api.bot.script.BotAim
import api.predef.ext.canUseWantedItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotSupplyMemory
import io.luna.game.model.mob.bot.memory.BotSupplyMemory.Stock

/**
 * Remembers supplies for native work the bot can perform, across skill changes and relogs. Each selected recipe
 * replaces the previous basket for its skill. All ingredients use the same number of batches.
 *
 * @author lare96
 */
object BotTrainingSupplies {
    private const val DAY = 24 * 60 * 60_000L

    @JvmStatic
    fun review(bot: Bot) {
        val memory = bot.memory ?: return
        val goals = memory.goals
        memory.supplies.review { plan ->
            val level = bot.skill(plan.skill()).staticLevel
            level >= plan.level() &&
                BotCombatActionHandler.wantsToTrain(bot, plan.skill()) &&
                (plan.aimTarget() == 0 || level < plan.aimTarget() && goals.aimSkill() == plan.skill() &&
                    goals.aimTarget() == plan.aimTarget())
        }
    }

    internal fun stock(bot: Bot, now: Long): Map<Int, Stock> = bot.memory?.supplies?.stock(now).orEmpty()

    /**
     * Keeps the exact weapon and rounds for one full Ranged visit available to the ordinary supply planners.
     */
    internal fun rememberRangedSession(bot: Bot, targets: Map<Int, Int>) {
        if (!bot.isRealBot() || bot.isTemporary || bot.isEventBot ||
            !BotCombatActionHandler.wantsToTrain(bot, Skill.RANGED)) return
        val memory = bot.memory ?: return
        val basket = targets.filter { (id, quantity) -> quantity > 0 &&
            io.luna.game.model.def.ItemDefinition.ALL.get(id).orElse(null)?.isTradeable == true && bot.canUseWantedItem(id)
        }.mapValues { (_, quantity) -> Stock(quantity, quantity) }
        if (basket.isEmpty()) {
            memory.supplies.forget(Skill.RANGED)
            return
        }
        val aim = if (memory.goals.aimSkill() == Skill.RANGED) memory.goals.aimTarget() else 0
        memory.supplies.remember(Skill.RANGED, bot.skill(Skill.RANGED).staticLevel, aim, basket,
            if (BotAim.plansAhead(bot)) 4 * DAY else 2 * DAY)
    }

    /**
     * Saves a prepared training basket. Legacy inventory scripts describe a carried batch, while finite native
     * production already supplies total quantities for its current job.
     */
    internal fun remember(bot: Bot, skill: Int?, items: List<Item>, tools: Set<Int> = emptySet(),
                          carriedBatch: Boolean = false) {
        if (skill == null || skill !in Skill.IDS || !bot.isRealBot() || bot.isTemporary || bot.isEventBot ||
            !BotCombatActionHandler.wantsToTrain(bot, skill)) return
        val memory = bot.memory ?: return
        val supplies = items.filter { it.amount > 0 && it.id !in tools && it.itemDef.isTradeable }
            .groupBy { it.itemDef.unnotedId.orElse(it.id) }
            .filterKeys { it != 995 && !BotReusableItems.isReusable(it) && bot.canUseWantedItem(it) }
        if (supplies.isEmpty()) {
            memory.supplies.forget(skill)
            return
        }
        if (supplies.size > 32) return
        val minimum = supplies.mapValues { (_, copies) ->
            copies.sumOf { it.amount.toLong() }.coerceAtMost(BotSupplyMemory.MAX_STOCK.toLong()).toInt()
        }
        val itemsPerAction = items.sumOf { if (it.id in tools || it.itemDef.isStackable) 0L else it.amount.toLong() }
        val trips = if (carriedBatch) (24L / itemsPerAction.coerceAtLeast(1L)).coerceIn(1L, 24L).toInt() else 1
        val plansAhead = BotAim.plansAhead(bot)
        val batches = minOf(trips * if (plansAhead) 4 else 2, minimum.minOf { (id, quantity) ->
            val unit = bot.world.economy.getPrice(id).coerceAtLeast(1L)
            (BotSupplyLots.paymentLimit(unit) / quantity).coerceAtLeast(1)
        })
        val basket = minimum.mapValues { (id, quantity) ->
            val required = quantity * minOf(trips, batches)
            if (skill == Skill.RUNECRAFTING && (id == game.bot.scripts.skills.CraftRuneBotScript.RUNE_ESSENCE ||
                    id == game.bot.scripts.skills.CraftRuneBotScript.PURE_ESSENCE)) {
                val previous = stock(bot, System.currentTimeMillis())[id]?.target() ?: 0
                val reserve = maxOf(previous.toLong(), 4L * quantity).coerceAtMost(4_000L).toInt()
                Stock(required, maxOf(required, reserve))
            } else Stock(required, quantity * batches)
        }
        val goals = memory.goals
        val aim = if (goals.aimSkill() == skill) goals.aimTarget().coerceAtLeast(0) else 0
        memory.supplies.remember(skill, bot.skill(skill).staticLevel, aim, basket, if (plansAhead) 4 * DAY else 2 * DAY)
    }
}
