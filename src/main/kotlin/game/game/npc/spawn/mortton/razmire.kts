package game.npc.spawn.mortton

import api.bot.zone.SubZone
import api.shop.dsl.ShopHandler
import game.content.mortton.MorttonDialogue
import game.content.mortton.ShadesOfMortton
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy

/**
 * Razmire Keelgan's general store in Mort'ton.
 */
ShopHandler.create("Razmire General Store.") {
    generalStore = true
    buy = BuyPolicy.ALL
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS

    sell {
        "Pot" x 3 every 100
        "Jug" x 2 every 100
        "Shears" x 2 every 100
        "Bucket" x 2 every 100
        "Tinderbox" x 2 every 100
        "Chisel" x 2 every 100
        "Hammer" x 5 every 100
        "Olive oil(3)" x 150 every 10
        "Vial of water" x 100 every 100
        "Pot of flour" x 100 every 10
        "Flamtaer hammer" x 3 every 10
        "Anti-dragon shield" x 10
        230 x 10_000 // Vial (noted)
    }

    botAccess {
        npcSeller(1, ShadesOfMortton.RAZMIRE_AFFLICTED, SubZone.MORTTON_SURFACE, MorttonDialogue.GENERAL)
    }

    open {
        npc2 += ShadesOfMortton.RAZMIRE
    }
}

/**
 * Razmire Keelgan's building supplies store in Mort'ton.
 */
ShopHandler.create("Razmire Builders Merchants.") {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS

    sell {
        "Plank" x 1000 every 10
        "Limestone brick" x 1000 every 10
        "Swamp paste" x 1000 every 10
    }

    botAccess {
        npcSeller(1, ShadesOfMortton.RAZMIRE_AFFLICTED, SubZone.MORTTON_SURFACE, MorttonDialogue.BUILDERS)
    }

    open {
        npc3 += ShadesOfMortton.RAZMIRE
    }
}
