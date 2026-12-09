package game.bot.scripts.skills

import api.bot.action.BotPotionTrip
import api.bot.action.TripPotionSupply
import api.bot.action.trading.BotPotionDemand
import api.bot.isRealBot
import game.player.item.consume.potion.PotionFamily
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Packs run-energy supplies after the course's admission and safety supplies have been banked.
 *
 * @author lare96
 */
internal class AgilityRunEnergy(private val bot: Bot) {
    companion object {
        private const val CARRIED_BOTTLES = 2
        private const val PURCHASE_DOSES = 6
        private const val SHOPPING_TIME = 45_000L
    }

    private val handler get() = bot.actionHandler
    private val variants get() = BotPotionDemand.energyFamilies(bot).flatMap { family ->
        family.ids.map { id -> id to family.doses(id) * BotPotionDemand.energyPerDose(family) }
    }.sortedByDescending { (_, energy) -> energy }
    private val carried get() = variants.sumOf { (id, _) -> bot.inventory.computeNonDynamicAmountForId(id) }

    fun canStock(): Boolean =
        carried == 0 && (BotPotionDemand.energyFamilies(bot).any { BotPotionDemand.physicalDoses(bot, it) > 0 } ||
            purchase() != null)

    suspend fun prepare(allowed: () -> Boolean) {
        if (!allowed() || !bot.bank.isOpen || bot.inventory.computeRemainingSize() < 1) return
        if (carried == 0 && variants.none { (id, _) -> bot.bank.contains(id) }) {
            val quote = purchase(minOf(CARRIED_BOTTLES, bot.inventory.computeRemainingSize()))
            if (quote != null) {
                val family = checkNotNull(PotionFamily.forId(quote.id))
                val deadline = System.currentTimeMillis() + SHOPPING_TIME
                val initialCoins = bot.inventory.computeNonDynamicAmountForId(Currency.COINS.id)
                withTimeoutOrNull(SHOPPING_TIME) {
                    val doses = family.doses(quote.id)
                    TripPotionSupply.buy(bot, quote, deadline, stillNeeded = {
                        BotPotionDemand.energyEligible(bot, family) &&
                            BotPotionDemand.deficitDoses(bot, family) > (quote.quantity - 1) * doses
                    }, allowed = allowed)
                }
                if (!allowed()) return
                if (!bot.bank.isOpen && withTimeoutOrNull(5_000L) { handler.banking.travelToBankOpen() } != true) return
                val stagedCoins = bot.inventory.computeNonDynamicAmountForId(Currency.COINS.id) - initialCoins
                if (stagedCoins > 0) handler.banking.deposit(Item(Currency.COINS.id, stagedCoins))
            }
        }
        var remaining = (CARRIED_BOTTLES - carried).coerceAtLeast(0)
        for ((id, _) in variants) {
            if (remaining == 0 || !allowed() || !bot.bank.isOpen) break
            val note = Item(id).itemDef.notedId.orElse(-1)
            if (note >= 0 && bot.inventory.contains(note)) handler.banking.depositAll(note)
            val quantity = minOf(remaining, bot.inventory.computeRemainingSize(), bot.bank.computeAmountForId(id))
            if (quantity > 0 && handler.banking.withdrawUnnoted(Item(id, quantity), allowed)) remaining -= quantity
        }
    }

    private fun purchase(capacity: Int = CARRIED_BOTTLES): BotPotionTrip.Quote? {
        if (!bot.isRealBot() || bot.isTemporary) return null
        val budget = BotPotionTrip.coins(bot) / 10L
        if (budget < 1L) return null
        val tiers = BotPotionDemand.energyFamilies(bot)
        val missing = BotPotionDemand.deficitDoses(bot, tiers.last()).coerceAtMost(PURCHASE_DOSES)
        if (missing < 1) return null
        val options = tiers.flatMap { family ->
            TripPotionSupply.quotes(bot, family).map {
                BotPotionDemand.Basket(it.id, family.doses(it.id), it.quantity, it.unitPrice)
            }
        }
        return BotPotionDemand.selectEnergyBasket(missing, budget, capacity, options)?.let {
            BotPotionTrip.Quote(it.id, it.quantity, it.unitPrice, shop = false)
        }
    }
}
