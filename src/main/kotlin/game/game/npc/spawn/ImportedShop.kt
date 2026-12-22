package game.npc.spawn

import api.predef.*
import api.shop.dsl.SellReceiver
import api.shop.dsl.ShopHandler
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.item.shop.Shop
import io.luna.util.parser.impl.ImportedNpcs

/**
 * The shops of the imported map areas.
 *
 * Their stock, restock times and prices are those of the shop pages of the Old School RuneScape wiki (2026-12-22), without
 * the items that revision 377 does not have. The shopkeepers are named by their Old School numbers.
 *
 * @author cbartram
 */
object ImportedShop {

    /**
     * Registers a shop and lets its [keepers] greet players and trade.
     *
     * @param name The name of the shop.
     * @param keepers The Old School numbers of the NPCs that run it.
     * @param pricing How the shop buys and sells what it stocks.
     * @param slot The slot of the "Trade" option, which is the third one of most keepers.
     * @param general Whether the shop buys everything.
     * @param stock The items for sale.
     */
    fun create(name: String, vararg keepers: Int, pricing: Shop.StockPricing, slot: Int = 3, general: Boolean = false,
               stock: SellReceiver.() -> Unit) {
        val ids = keepers.map { ImportedNpcs.npc(it) }
        ShopHandler.create(name) {
            generalStore = general
            buy = if (general) BuyPolicy.ALL else BuyPolicy.EXISTING
            restock = RestockPolicy.BALANCED
            currency = Currency.COINS
            stockPricing = pricing
            sell(stock)
            open {
                when (slot) {
                    3 -> npc2 += ids
                    4 -> npc3 += ids
                    5 -> npc5 += ids
                    else -> throw IllegalArgumentException("Nobody trades with option $slot.")
                }
            }
        }
        for (id in ids) npc1(id) { GeneralStore.greet(plr, id, name) }
    }
}
