package game.npc.spawn.alKharid

import api.predef.*
import api.shop.dsl.ShopHandler
import game.content.familyCrest.FamilyCrestQuest
import game.content.familyCrest.FitzharmonDialogue
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * The [Npc] id for the gem trader.
 */
val GEM_TRADER_ID = 540

/**
 * The name of the shop.
 */
val SHOP_NAME = "Gem Trader."

/**
 * Gem Trader in Al-Kharid.
 */
ShopHandler.create(SHOP_NAME) {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.SLOW
    currency = Currency.COINS

    sell {
        "Uncut sapphire" x 0
        "Uncut emerald" x 0
        "Uncut ruby" x 0
        "Uncut diamond" x 0
        "Sapphire" x 0
        "Emerald" x 0
        "Ruby" x 0
        "Diamond" x 0
    }

    open {
        npc2 += GEM_TRADER_ID
    }
}

/*
 * Handles the gem trader's first npc option dialogue.
 *
 * The player can either open the gem shop or decline it.
 */
npc1(GEM_TRADER_ID) {
    val trader = targetNpc
    val options = mutableListOf(
        DialogueOption("Yes please.") { p ->
            p.newDialogue().player("Yes please.")
                .then { it.overlays.open(ShopInterface(world, SHOP_NAME)) }.open()
        },
        DialogueOption("No thank you.") { p ->
            p.newDialogue().player("No thank you.").npc(trader.id, "Eh, suit yourself.").open()
        })
    if (FamilyCrestQuest.stage(plr) == FamilyCrestQuest.AVAN_HINT) {
        options += DialogueOption(FitzharmonDialogue.TRADER_HINT) { p ->
            p.newDialogue().npc(trader.id, "I saw a man in a yellow cape asking where to find perfect gold.",
                "I sent him north to the mine by the scorpions.")
                .then { FamilyCrestQuest.advance(it, trader, FamilyCrestQuest.AVAN_HINT) }.open()
        }
    }
    plr.newDialogue()
        .npc(targetNpc.id, "Good day to you traveller.", "Would you be interested in buying some gems?")
        .options(options).open()
}
