package api.bot.boss

import api.bot.bank.BankFood
import io.luna.game.model.mob.bot.Bot

/**
 * Chooses real provisions by their remaining healing and individual bites for each kind of boss trip.
 * Half-eaten foods retain only their remaining bites; drinks and non-food leftovers never supply the budget.
 * The budget type, the counting, the plan and the withdrawal are the bank package's ([BankFood]); this keeps each
 * trip's budget, its readiness checks and the eating.
 *
 * @author lare96
 */
internal object BossFood {
    /**
     * Gives grouped outings smaller budgets while retaining stronger recovery for dangerous bosses.
     */
    fun policy(target: BossTarget, group: Boolean): BankFood.Budget = when (target) {
        BossTarget.MOLE -> if (group) BankFood.Budget(7, 140) else BankFood.Budget(10, 224)
        BossTarget.KBD -> if (group) BankFood.Budget(8, 180) else BankFood.Budget(12, 252)
        BossTarget.CHAOS_ELEMENTAL -> if (group) BankFood.Budget(10, 220) else BankFood.Budget(14, 280)
        BossTarget.KALPHITE_QUEEN -> if (group) BankFood.Budget(11, 240) else BankFood.Budget(14, 280)
    }

    /**
     * Verifies that the owned inventory and bank can supply a complete trip within twenty food slots.
     */
    fun ownedReady(bot: Bot, target: BossTarget, group: Boolean): Boolean =
        BankFood.plan(BankFood.stock(bot.inventory, bot.bank), policy(target, group)) != null

    /**
     * Sums only usable remaining healing physically carried by this participant.
     */
    fun carriedHealing(bot: Bot, target: BossTarget, group: Boolean): Int =
        BankFood.carriedHealing(bot, policy(target, group))

    /**
     * Keeps at least two qualifying bites for leaving the encounter.
     */
    fun reserveHealing(target: BossTarget, group: Boolean): Int = policy(target, group).minimumBiteHealing * 2

    /**
     * Withdraws the missing real healing through the native bank handler after tools have occupied their slots.
     * Partial or falsely acknowledged withdrawals fail without discarding or replacing any received items.
     */
    suspend fun withdraw(bot: Bot, target: BossTarget, group: Boolean): Boolean =
        BankFood.takeHealing(bot, policy(target, group))

    /**
     * Takes one native bite from a qualifying carried portion, preferring stronger and already-started food.
     */
    suspend fun eat(bot: Bot, target: BossTarget, group: Boolean): Boolean = eat(bot, policy(target, group))

    suspend fun eat(bot: Bot, budget: BankFood.Budget): Boolean {
        val selected = bot.inventory.withIndex().mapNotNull { (slot, item) ->
            if (item == null) null
            else BankFood.portion(item.id)?.takeIf { it.biteHealing >= budget.minimumBiteHealing }
                ?.let { Triple(slot, item.id, it) }
        }.maxWithOrNull(compareBy<Triple<Int, Int, BankFood.Portion>> { it.third.biteHealing }
            .thenBy { -it.third.remainingBites }) ?: return false
        return bot.actionHandler.inventory.eat(selected.first, selected.second)
    }
}
