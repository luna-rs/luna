package game.npc.spawn.falador

import api.predef.*
import api.shop.dsl.ShopHandler
import game.npc.spawn.GeneralStore
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy

/**
 * The general store in Falador, run by a shop keeper and an assistant.
 */
ShopHandler.create("Falador General Store") {
    generalStore = true
    buy = BuyPolicy.ALL
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS

    sell {
        "Pot" x 5 every 10
        "Jug" x 2 every 100
        "Shears" x 2 every 100
        "Bucket" x 3 every 10
        "Bowl" x 2 every 50
        "Cake tin" x 2 every 50
        "Tinderbox" x 2 every 100
        4531 x 10 every 100 // Lit candle lantern.
        "Chisel" x 2 every 100
        "Hammer" x 5 every 100
        "Newcomer map" x 5 every 100
        "Anti-dragon shield" x 10
        230 x 10_000 // Vial (noted)
    }

    open {
        npc2 += 526
        npc2 += 527
    }
}

listOf(526, 527).forEach { id ->
    npc1(id) { GeneralStore.greet(plr, id, "Falador General Store") }
}
