package api.bot.boss

import api.bot.bank.BankFood
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.bot.Bot

/**
 * Chooses real provisions by their remaining healing and individual bites for each kind of boss trip.
 * Half-eaten foods retain only their remaining bites; drinks and non-food leftovers never supply the budget.
 * The counting, the plan and the withdrawal are the bank package's ([BankFood]); this keeps each trip's budget, its
 * readiness checks and the eating, and forwards the rest under its old names.
 *
 * @author lare96
 */
internal object BossFood {
    /**
     * One trip's healing budget and minimum useful bite, independent of item names or ownership location.
     *
     * @property minimumBiteHealing Smallest individual heal accepted for this trip.
     * @property requiredHealing Total remaining healing needed before departure.
     * @author lare96
     */
    data class Policy(val minimumBiteHealing: Int, val requiredHealing: Int)

    /**
     * Gives grouped outings smaller budgets while retaining stronger recovery for dangerous bosses.
     */
    fun policy(target: BossTarget, group: Boolean): Policy = when (target) {
        BossTarget.MOLE -> if (group) Policy(7, 140) else Policy(10, 224)
        BossTarget.KBD -> if (group) Policy(8, 180) else Policy(12, 252)
        BossTarget.CHAOS_ELEMENTAL -> if (group) Policy(10, 220) else Policy(14, 280)
        BossTarget.KALPHITE_QUEEN -> if (group) Policy(11, 240) else Policy(14, 280)
    }

    /**
     * The edible remainder of one item ([BankFood.portion]).
     */
    fun portion(id: Int): BankFood.Portion? = BankFood.portion(id)

    /**
     * What to take from [stock] to meet [policy] ([BankFood.plan]).
     */
    fun plan(stock: Map<Int, Int>, policy: Policy, slots: Int = BankFood.HEALING_SLOTS): List<Item>? =
        BankFood.plan(stock, policy.requiredHealing, policy.minimumBiteHealing, slots)

    fun availableHealing(stock: Map<Int, Int>, policy: Policy): Int =
        BankFood.availableHealing(stock, policy.minimumBiteHealing)

    /**
     * The food physically held in [containers] ([BankFood.stock]).
     */
    fun stock(vararg containers: ItemContainer): Map<Int, Int> = BankFood.stock(*containers)

    /**
     * Verifies that the owned inventory and bank can supply a complete trip within twenty food slots.
     */
    fun ownedReady(bot: Bot, target: BossTarget, group: Boolean): Boolean =
        plan(stock(bot.inventory, bot.bank), policy(target, group)) != null

    /**
     * Sums only usable remaining healing physically carried by this participant.
     */
    fun carriedHealing(bot: Bot, target: BossTarget, group: Boolean): Int = carriedHealing(bot, policy(target, group))

    fun carriedHealing(bot: Bot, policy: Policy): Int = BankFood.carriedHealing(bot, policy.minimumBiteHealing)

    /**
     * Keeps at least two qualifying bites for leaving the encounter.
     */
    fun reserveHealing(target: BossTarget, group: Boolean): Int = policy(target, group).minimumBiteHealing * 2

    /**
     * Withdraws the missing real healing through the native bank handler after tools have occupied their slots.
     * Partial or falsely acknowledged withdrawals fail without discarding or replacing any received items.
     */
    suspend fun withdraw(bot: Bot, target: BossTarget, group: Boolean): Boolean = withdraw(bot, policy(target, group))

    suspend fun withdraw(bot: Bot, policy: Policy): Boolean =
        BankFood.takeHealing(bot, policy.requiredHealing, policy.minimumBiteHealing)

    /**
     * Takes one native bite from a qualifying carried portion, preferring stronger and already-started food.
     */
    suspend fun eat(bot: Bot, target: BossTarget, group: Boolean): Boolean = eat(bot, policy(target, group))

    suspend fun eat(bot: Bot, policy: Policy): Boolean {
        val selected = bot.inventory.withIndex().mapNotNull { (slot, item) ->
            if (item == null) null else portion(item.id)?.takeIf { it.biteHealing >= policy.minimumBiteHealing }
                ?.let { Triple(slot, item.id, it) }
        }.maxWithOrNull(compareBy<Triple<Int, Int, BankFood.Portion>> { it.third.biteHealing }
            .thenBy { -it.third.remainingBites }) ?: return false
        return bot.actionHandler.inventory.eat(selected.first, selected.second)
    }
}
