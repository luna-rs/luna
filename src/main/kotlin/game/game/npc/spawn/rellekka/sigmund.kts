package game.npc.spawn.rellekka

import api.predef.*
import api.shop.dsl.ShopHandler
import game.content.fremennikTrials.MerchantTrial
import game.npc.spawn.GeneralStore
import io.luna.game.model.item.shop.BuyPolicy
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.item.shop.RestockPolicy
import io.luna.game.model.mob.dialogue.DialogueUtils
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.dialogue.Expression

/**
 * Sigmund The Merchant's general store in Rellekka.
 */
ShopHandler.create("Sigmund The Merchant") {
    generalStore = true
    buy = BuyPolicy.ALL
    restock = RestockPolicy.BALANCED
    currency = Currency.COINS

    sell {
        "Tinderbox" x 2 every 500
        "Rope" x 10 every 200
        "Pestle and mortar" x 3 every 500
        "Pot" x 3 every 500
        "Cooked meat" x 2 every 500
        "Bread" x 10 every 500
        "Spade" x 10 every 500
        "Candle" x 10 every 500
        "Chisel" x 10 every 500
        "Hammer" x 10 every 500
        "Vial" x 10 every 500
        230 x 9_990 every 500 // Vial (noted)
        "Vial of water" x 10 every 200
        "Bucket" x 10 every 500
        "Bucket of water" x 10 every 200
        "Egg" x 10 every 200
        "Potato" x 10 every 200
        "Cabbage" x 10 every 200
        "Anti-dragon shield" x 10
    }

    open {
        npc2 += 1282
    }
}

val fremennik = Fremennik

npc1(1282) {
    val recordedName = fremennik.nameOf(plr)
    val name = recordedName.ifEmpty { plr.username }
    val kin = if (plr.appearance.isFemale) "sister" else "brother"
    plr.newDialogue()
        .player("Hello there!")
        .npc(1282, Expression.QUIZZICAL,
             *DialogueUtils.splitChatLines(if (recordedName.isEmpty()) "Greetings! What can I do for you?"
                 else "Greetings again $kin $name! What can I do for you this day?"))
        .options(MerchantTrial.menu(plr, targetNpc.id, DialogueOption("Can I see your wares?") {
            it.newDialogue()
                .player(Expression.QUIZZICAL, "Can I see your wares?")
                .npc(1282, Expression.HAPPY, "Certainly, $name.")
                .then { GeneralStore.open(it, "Sigmund The Merchant") }
                .open()
        }, DialogueOption("Nothin thanks.") {
            it.newDialogue()
                .player(Expression.HAPPY, "Nothing thanks.")
                .npc(1282, Expression.HAPPY, *DialogueUtils.splitChatLines(
                    "Well, feel free to stop by anytime that you wish $name. You are always welcome here!"))
                .open()
        }))
        .open()
}
