package game.npc.spawn.legendsGuild

import api.shop.dsl.ShopHandler
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy

/**
 * Legends Guild Shop of Useful Items on the 3rd floor of the Legends' Guild (west side).
 */
ShopHandler.create("Legends Guild Shop of Useful Items.") {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.SLOW
    currency = Currency.COINS

    sell {
        "Mithril seeds" x 60
        "Dusty key" x 50
        1542 x 30 // Maze key
        "Shield right half" x 10
        1052 x 30
    }

    open {
        npc2 += 933
    }
}
