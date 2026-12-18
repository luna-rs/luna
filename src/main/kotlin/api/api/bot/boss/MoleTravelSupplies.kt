package api.bot.boss

import api.bot.action.BotSupplySources
import api.bot.action.stockIdFor
import api.bot.bank.BankFetch
import api.bot.webwalk.plan.BankAccess
import api.predef.firemaking
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.GiantMoleTrip
import game.skill.firemaking.Firemaking
import game.skill.firemaking.lightSource.LightSource
import io.luna.game.model.Entity
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.bot.Bot

/**
 * Sources the spade and enclosed light for a Mole trip from owned stock or ordinary GP shops.
 * Each bot funds its own purchases within the caller's allowance.
 *
 * @author lare96
 */
internal object MoleTravelSupplies {
    private val coins = Currency.COINS.id

    /**
     * A native shop with one usable item in stock at the quoted ceiling.
     *
     * @author lare96
     */
    private data class Purchase(val id: Int, val shop: Shop, val ceiling: Int)

    fun canPrepare(bot: Bot, maximumCoins: Long = Long.MAX_VALUE): Boolean =
        shoppingList(bot, maximumCoins) != null

    suspend fun prepare(bot: Bot, allowed: () -> Boolean): Boolean {
        if (GiantMoleTrip.ensureLit(bot)) return true
        if (!buyMissing(bot, Long.MAX_VALUE, allowed)) return false
        if (GiantMoleTrip.ensureLit(bot)) return true
        return BankFetch.visit(bot, BankFetch.Route.At { meetingBank(bot, allowed) }, restoreNoteMode = true,
                               allowed = allowed) {
            bot.actionHandler.banking.clickBankingMode(false)
            if (GiantMoleTrip.collect(bot)) BankFetch.Result.Fetched else BankFetch.Result.NotBanked(emptyList())
        }.fetched && GiantMoleTrip.ensureLit(bot)
    }

    /**
     * Buys only the missing travel tools. The ordinary boss script handles final loadout banking.
     */
    suspend fun buyMissing(bot: Bot, maximumCoins: Long, allowed: () -> Boolean): Boolean {
        val orders = shoppingList(bot, maximumCoins) ?: return false
        return orders.isEmpty() || buy(bot, orders, allowed)
    }

    private fun shoppingList(bot: Bot, maximumCoins: Long): List<Purchase>? {
        val orders = ArrayList<Purchase>(2)
        if (!GiantMoleTrip.lightOwned(bot)) {
            val usableUnlit = LightSource.entries.any {
                !it.naked && it.brightness > 0 && bot.firemaking.level >= it.level &&
                    bot.itemTracker.contains(it.unlit)
            }
            val tinderbox = if (usableUnlit) quote(bot, Firemaking.TINDERBOX) else null
            orders += tinderbox ?: quote(bot, LightSource.CANDLE_LANTERN.lit) ?: return null
        }
        if (!bot.itemTracker.contains(GiantMoleTrip.SPADE)) {
            orders += quote(bot, GiantMoleTrip.SPADE) ?: return null
        }
        val wallet = bot.inventory.computeNonDynamicAmountForId(coins).toLong() +
            bot.bank.computeNonDynamicAmountForId(coins)
        val budget = minOf(wallet, maximumCoins, Int.MAX_VALUE.toLong())
        return orders.takeIf { it.sumOf { order -> order.ceiling.toLong() } <= budget }
    }

    private fun quote(bot: Bot, id: Int): Purchase? =
        BotSupplySources.visits(bot, id, 1)
            .asSequence()
            .filter { it.quantity == 1 && it.unitPrice in 1L..Int.MAX_VALUE.toLong() && it.shop?.stockIdFor(id) == id }
            .minWithOrNull(compareBy<BotSupplySources.VisitQuote> { it.distance }.thenBy { it.unitPrice })
            ?.let { Purchase(id, checkNotNull(it.shop), it.unitPrice.toInt()) }

    private suspend fun buy(bot: Bot, orders: List<Purchase>, allowed: () -> Boolean): Boolean {
        val handler = bot.actionHandler
        val heldCoins = bot.inventory.computeNonDynamicAmountForId(coins)
        val shortfall = (orders.sumOf { it.ceiling } - heldCoins).coerceAtLeast(0)
        val items = orders.map { Item(it.id) }.toMutableList()
        if (shortfall > 0) items += Item(coins, shortfall)
        if (!allowed() || !bot.inventory.hasSpaceForAll(items)) return false
        if (shortfall > 0 && !BankFetch.fetch(bot, BankFetch.Route.At { meetingBank(bot, allowed) },
                                              restoreNoteMode = true, allowed = allowed) {
                more(coins, shortfall)
            }.fetched) return false
        try {
            for ((id, shop, ceiling) in orders) {
                if (!allowed() || handler.shop.travelToShop(shop, allowed) == null ||
                    !allowed() || !handler.shop.canTradeWith(shop) || !handler.shop.buyQuoted(shop, id, 1, ceiling))
                    return false
            }
            return GiantMoleTrip.suppliesOwned(bot)
        } finally {
            if (bot.overlays.has(ShopInterface::class.java)) bot.overlays.closeWindows()
        }
    }

    /**
     * Walks to the mole team's meeting point and its nearest bank.
     *
     * @return The booth or banker there, or `null` if the bot couldn't get there or the nearest bank is elsewhere.
     */
    private suspend fun meetingBank(bot: Bot, allowed: () -> Boolean): Entity? {
        val handler = bot.actionHandler
        val meeting = BossRecruitment.meetingBank(bot, BossTarget.MOLE)
        if (!allowed() || !handler.webWalkTo(meeting, radius = 4, bank = BankAccess.NONE, fallback = false))
            return null
        val bank = handler.webWalkToNearestBank(fallback = false) ?: return null
        return bank.takeIf { allowed() && meeting.area.contains(it.position) }
    }
}
