package game.bot.scripts.skills

import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplySources
import api.bot.action.BotSupplySources.VisitQuote
import api.bot.action.stockIdFor
import api.bot.action.trading.BotTradeIntentions
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.bot.script.ProfitGatheringGoal
import api.bot.zone.SubZone
import api.predef.SKILL_THIEVING
import api.predef.ext.get
import api.predef.ext.totalItemAmount
import api.predef.thieving
import game.content.sailing.Sailing
import game.item.weaponPoison.CleaningCloth.CLOTH
import game.item.weaponPoison.CleaningCloth.KARAMJAN_RUM
import game.item.weaponPoison.CleaningCloth.SILK
import game.skill.thieving.stealFromStall.ThievingStallType
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Makes one reusable cloth for personal use. Buys the rum on Karamja and uses it before leaving.
 *
 * @author lare96
 */
internal class CleaningClothSupplyScript private constructor(
    bot: Bot,
    private val duration: Duration,
    private val silk: VisitQuote?,
    private val rum: VisitQuote?
) : DynamicBotScript(bot) {
    companion object {
        private val coins = Currency.COINS.id
        private const val roundTripFare = Sailing.FARE * 2

        fun forPersonalUse(bot: Bot, duration: Duration): BotScript? {
            if (duration <= Duration.ZERO || bot.totalItemAmount(CLOTH) > 0 ||
                !BotTradeIntentions.hasUnmetPersonalSupplyDemand(bot, CLOTH)) return null
            val trip = minOf(duration, 12.minutes)
            if (SILK in bot.inventory && KARAMJAN_RUM in bot.inventory)
                return CleaningClothSupplyScript(bot, trip, null, null)

            val ownsSilk = SILK in bot.inventory || SILK in bot.bank
            // The catalogue can already use ingredients stored at the bank.
            if (ownsSilk && (KARAMJAN_RUM in bot.inventory || KARAMJAN_RUM in bot.bank)) return null
            val budget = bot.totalItemAmount(coins).toLong() - roundTripFare
            val rum = shop(bot, KARAMJAN_RUM, budget) ?: return null
            if (!ownsSilk) {
                BotTradeIntentions.recordStockTarget(bot, SILK, 1)
                val stall = ThievingStallType.SILK
                val zone = SubZone.ARDOUGNE_SQUARE_THIEVING
                if (minOf(bot.thieving.staticLevel, bot.thieving.level) >= stall.level &&
                    BotCombatActionHandler.mayGainExperience(bot, SKILL_THIEVING) && zone.entryBlocker(bot) == null) {
                    val goal = ProfitGatheringGoal.aimRestock(bot, SILK, 1, trip)
                    if (goal != null) return StealBotScript(bot, setOf(stall), trip, mutableListOf(zone)).also {
                        it.profitGathering = goal
                    }
                }
            }
            val silk = if (ownsSilk) null else shop(bot, SILK, budget - rum.unitPrice) ?: return null
            return CleaningClothSupplyScript(bot, trip, silk, rum)
        }

        private fun shop(bot: Bot, item: Int, budget: Long): VisitQuote? =
            BotSupplySources.visits(bot, item, 1)
                .filter { it.unitPrice in 1..budget && it.shop?.stockIdFor(item) == item }
                .minByOrNull { it.distance }
    }

    override suspend fun run(): Boolean {
        withTimeoutOrNull(duration.inWholeMilliseconds) {
            if (!current()) return@withTimeoutOrNull
            if (SILK !in bot.inventory || KARAMJAN_RUM !in bot.inventory) {
                val price = (roundTripFare + (silk?.unitPrice ?: 0) + (rum?.unitPrice ?: 0)).toInt()
                if (!prepare(price)) {
                    bot.log("Could not prepare supplies for a cleaning cloth.")
                    return@withTimeoutOrNull
                }
                if (SILK !in bot.inventory && !buy(SILK, silk)) return@withTimeoutOrNull
                if (KARAMJAN_RUM !in bot.inventory && !buy(KARAMJAN_RUM, rum)) return@withTimeoutOrNull
            }
            if (isActionSafe() && !isPaused() && !isTerminated() && handler.inventory.useItem(KARAMJAN_RUM).onItem(SILK)) {
                waitFor(4.seconds) { CLOTH in bot.inventory }
            }
        }
        return true
    }

    private suspend fun prepare(price: Int): Boolean {
        val inventory = bot.inventory
        fun ready() = inventory.computeAmountForId(coins) >= price &&
            (silk != null || SILK in inventory) &&
            inventory.hasSpaceForAll(listOfNotNull(Item(SILK).takeIf { SILK !in inventory },
                Item(KARAMJAN_RUM).takeIf { KARAMJAN_RUM !in inventory }))
        if (ready()) return true
        if (!handler.banking.travelToBankOpen() || !current() ||
            !handler.banking.depositInventory(setOf(coins, SILK, KARAMJAN_RUM))) return false
        val missing = price - inventory.computeAmountForId(coins)
        if (missing > 0 && !handler.banking.withdrawUnnoted(Item(coins, missing), ::current)) return false
        if (silk == null && SILK !in inventory &&
            !handler.banking.withdrawUnnoted(Item(SILK), ::current)) return false
        return ready()
    }

    private suspend fun buy(item: Int, source: VisitQuote?): Boolean {
        val shop = source?.shop ?: return false
        val overlay = handler.shop.travelToShop(shop, ::current)
        if (overlay == null) {
            bot.log("Could not open ${shop.name} for cleaning-cloth supplies.")
            return false
        }
        try {
            val bought = current() && handler.shop.buyQuoted(shop, item, 1, source.unitPrice.toInt()) &&
                item in bot.inventory
            if (!bought && current()) bot.log("Cleaning-cloth supply purchase was unavailable at ${shop.name}.")
            return bought
        } finally {
            if (bot.overlays[ShopInterface::class] === overlay) handler.widgets.clickCloseInterface()
        }
    }

    private fun current(): Boolean = isActionSafe() && !isPaused() && !isTerminated() &&
        !bot.client.isPendingLogout && bot.totalItemAmount(CLOTH) == 0 &&
        BotTradeIntentions.hasUnmetPersonalSupplyDemand(bot, CLOTH)
}
