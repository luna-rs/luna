/*
 * Stock and restock data adapted from LostCityRS/Content, revision
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50, scripts/_unpack/727/all.inv
 * and scripts/areas/area_burthorpe/configs/burthrope.inv.
 */
package game.npc.spawn.portSarim

import api.predef.*
import api.shop.dsl.ShopHandler
import game.content.piratesTreasure.PiratesTreasure as Quest
import game.npc.spawn.GeneralStore
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.item.shop.Shop

// Lost City inventory: wydinstore.
ShopHandler.create("Food Store") {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS
    stockPricing = Shop.StockPricing(0.7, 0.01, 1.0)

    sell {
        1933 x 3 every 100 // Pot of flour
        2132 x 1 every 100 // Raw beef
        2138 x 1 every 100 // Raw chicken
        1965 x 3 every 100 // Cabbage
        1963 x 3 every 100 // Banana
        1951 x 1 every 100 // Redberries
        2309 x 0 every 100 // Bread
        1973 x 1 every 100 // Chocolate bar
        1985 x 3 every 100 // Cheese
        1982 x 3 every 100 // Tomato
        1942 x 1 every 100 // Potato
    }

    open {
        npc2 += 557
    }
}

npc1(Quest.WYDIN) {
    if (Quest.stage(plr) != Quest.FETCH_RUM || Quest.employed(plr)) {
        GeneralStore.open(plr, "Food Store")
    } else {
        plr.newDialogue().npc(Quest.WYDIN, "Welcome to my food store! Would you like to buy anything?")
            .options("Yes please.", { GeneralStore.open(it, "Food Store") },
                     "No, thank you.", {},
                     "Can I get a job here?", {
                         val offer = it.newDialogue().npc(Quest.WYDIN, "Have you got your own white apron?")
                         if (Quest.APRON in it.inventory || Quest.APRON in it.equipment) {
                             offer.player("Yes, I have one right here.").then { applicant ->
                                 if (Quest.hire(applicant)) {
                                     applicant.newDialogue().npc(Quest.WYDIN, "You're hired! Go through to the back and tidy up.").open()
                                 }
                             }
                         } else {
                             offer.npc(Quest.WYDIN, "You need a white apron to work here.")
                         }
                         offer.open()
                     }).open()
    }
}
