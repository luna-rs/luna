package engine.bank

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * The bank's "last X" and "All but 1" amounts, offered by the client as extra menu rows on the bank's items and on
 * the inventory beside them.
 *
 * Such a row sends a virtual button ([Banking.LAST_X_BUTTON] or [Banking.ALL_BUT_ONE_BUTTON]), then the item's
 * ordinary X option. The button picks the amount here and the X option takes it instead of asking for one. The client
 * writes both messages at once, so a picked amount is good for one bank item click in the tick of its button, and any
 * other bank item click drops it. Then a pick whose X click the server dropped (its slot changed meanwhile) cannot
 * reach a later X click. An X click without a picked amount asks, so a pick that is lost or read a tick early costs
 * only the prompt.
 *
 * @author cbartram
 */
object BankAmounts {

    /**
     * The amounts a virtual button can pick.
     */
    enum class Amount {

        /**
         * The amount the player last entered for X, kept in [PersistentVarp.BANK_LAST_X].
         */
        LAST_X,

        /**
         * Everything but one of the item.
         */
        ALL_BUT_ONE
    }

    /**
     * An amount picked by a virtual button, and the tick it was picked in.
     */
    private class Picked(val amount: Amount, val tick: Long)

    private var Player.pickedBankAmount by Attr.nullableObj(Picked::class)

    /**
     * Picks [amount] for the next bank item click of [plr].
     */
    fun pick(plr: Player, amount: Amount) {
        plr.pickedBankAmount = Picked(amount, plr.world.currentTick)
    }

    /**
     * Drops the amount [plr] picked, if any. Every bank item click does this.
     */
    fun drop(plr: Player) {
        plr.pickedBankAmount = null
    }

    /**
     * Takes the amount [plr] picked for this X click and drops it.
     *
     * @param held How many of the clicked item the side it leaves holds.
     * @return The amount to move, or `null` to ask for one: nothing was picked, the pick is from an earlier tick, or
     * no X amount was entered yet. All but 1 of a single item is `0`, which moves nothing.
     */
    fun take(plr: Player, held: Int): Int? {
        val picked = plr.pickedBankAmount ?: return null
        drop(plr)
        if (plr.world.currentTick != picked.tick) {
            return null
        }
        return when (picked.amount) {
            Amount.LAST_X -> lastX(plr).takeIf { it > 0 }
            Amount.ALL_BUT_ONE -> (held - 1).coerceAtLeast(0)
        }
    }

    /**
     * The amount [plr] last entered for X, or `0` if none.
     */
    fun lastX(plr: Player): Int = plr.varpManager.getValue(PersistentVarp.BANK_LAST_X)

    /**
     * Keeps [value] as the amount [plr] last entered for X and shows it to the client, which offers it as a menu row.
     */
    fun rememberX(plr: Player, value: Int) {
        if (value > 0 && value != lastX(plr)) {
            plr.varpManager.setAndSendValue(PersistentVarp.BANK_LAST_X, value)
        }
    }

    /**
     * The amount a left click on a bank item moves, chosen with the quantity buttons the client draws on the bank. The
     * client reads the choice from [PersistentVarp.BANK_QUANTITY] and puts the matching option on top of each item's
     * menu, so the server never needs it to move an item.
     */
    enum class Quantity {
        ONE,
        FIVE,
        TEN,

        /**
         * The amount last entered for X, [lastX].
         */
        X,
        ALL;

        companion object {
            val ALL_QUANTITIES = values().toList()
        }
    }

    /**
     * The quantity [plr] has chosen, [Quantity.ONE] for a value the client could not have sent.
     */
    fun quantity(plr: Player): Quantity =
        Quantity.ALL_QUANTITIES.getOrElse(plr.varpManager.getValue(PersistentVarp.BANK_QUANTITY)) { Quantity.ONE }

    /**
     * Chooses [quantity] for [plr]. Choosing X before any amount was entered for X asks for one first, as
     * [askCustomQuantity] does. The value is always sent back, so a client that switched its buttons early is put right.
     */
    fun chooseQuantity(plr: Player, quantity: Quantity) {
        if (quantity == Quantity.X && lastX(plr) <= 0) {
            plr.varpManager.sendValue(PersistentVarp.BANK_QUANTITY)
            askCustomQuantity(plr)
            return
        }
        plr.varpManager.setAndSendValue(PersistentVarp.BANK_QUANTITY, quantity.ordinal)
    }

    /**
     * Asks [plr] for the X amount, keeps it as the last X and chooses X, as the "Set custom quantity" option of the X
     * button does. An amount below 1 changes nothing.
     */
    fun askCustomQuantity(plr: Player) {
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) {
                if (value > 0) {
                    rememberX(player, value)
                    player.varpManager.setAndSendValue(PersistentVarp.BANK_QUANTITY, Quantity.X.ordinal)
                }
            }
        })
    }
}
