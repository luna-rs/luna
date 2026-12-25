package game.npc.spawn.portPhasmatys

import api.predef.on
import api.shop.dsl.ShopHandler
import game.content.quests.QuestGates
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.mob.varp.Varbit

// The docks spawn the multi-NPC. The 377 client shows Ak-Haranu (1688) at Ghosts Ahoy stages 4 through 8.
val AK_HARANU_MULTI = 1687
val GHOSTS_AHOY_VARBIT = 217
val showTrader = !QuestGates.enabled()

// TODO Read the player's Ghosts Ahoy stage when the quest is implemented.
on(LoginEvent::class) {
    plr.sendVarbit(Varbit(GHOSTS_AHOY_VARBIT, if (showTrader) 4 else 0))
}

/**
 * Ak-Haranu's Exotic Shop located on the Port Phasmatys docks.
 */
ShopHandler.create("Ak-Haranu's Exotic Shop.") {
    buy = BuyPolicy.EXISTING
    restock = RestockPolicy.SLOW
    currency = Currency.COINS

    sell {
        "Bolt rack" x 5000
    }

    open {
        if (showTrader) npc2 += AK_HARANU_MULTI
    }
}
