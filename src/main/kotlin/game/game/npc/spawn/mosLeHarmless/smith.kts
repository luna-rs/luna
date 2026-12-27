/*
 * Stock and restock data adapted from LostCityRS/Content, revision
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50, scripts/_unpack/727/all.inv
 * and scripts/areas/area_burthorpe/configs/burthrope.inv.
 */
package game.npc.spawn.mosLeHarmless

import api.predef.*
import api.shop.dsl.ShopHandler
import game.npc.spawn.Bartender
import game.npc.spawn.GeneralStore
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

// Lost City inventory: smithsshop.
ShopHandler.create("Smithing Smith's Shop") {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS

    sell {
        1321 x 5 every 100 // Bronze scimitar
        1323 x 3 every 200 // Iron scimitar
        1325 x 2 every 600 // Steel scimitar
        1329 x 1 every 4000 // Mithril scimitar
        2347 x 1 every 100 // Hammer
    }

    open {
        npc2 += 3162
    }
}

// Fixed prices from Lost City 377, scripts/_unpack/377/all.obj.
fun blade(id: Int, price: Int): DialogueOption {
    val name = itemName(id)
    return DialogueOption("$name (${"%,d".format(price)} coins)") {
        Bartender.serve(it, id, price, "I don't have enough coins.", "You buy the $name from Smith.")
    }
}

npc1(3162) {
    plr.newDialogue()
        .npc(targetNpc.id, "I've got a few blades set aside for the crew.", "Which one takes yer fancy?")
        .options(listOf(
            blade(7140, 2_560), // Lucky cutlass
            blade(7141, 1_040), // Harry's cutlass
            blade(7142, 25_600), // Rapier
            DialogueOption("Show me your shop.") { GeneralStore.open(it, "Smithing Smith's Shop") },
            DialogueOption("No thanks.") {}
        ))
        .open()
}
