package engine.bank

import api.predef.*
import io.luna.game.event.impl.WidgetItemClickEvent
import io.luna.game.event.impl.WidgetItemClickEvent.*
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.overlay.NumberInput

/**
 * Sets the withdraw mode if the banking interface is open.
 */
fun setWithdrawMode(plr: Player, value: Boolean) {
    if (plr.bank.isOpen) {
        plr.varpManager.setAndSendValue(PersistentVarp.WITHDRAW_AS_NOTE, if (value) 1 else 0)
    }
}

/**
 * Deposit an item.
 */
fun deposit(msg: WidgetItemClickEvent, amount: Int? = null) {
    val inv = msg.plr.inventory
    val bank = msg.plr.bank
    when (amount) {
        null -> bank.deposit(msg.index, inv.computeAmountForId(msg.itemId))
        else -> bank.deposit(msg.index, amount)
    }
}

/**
 * Withdraw an item.
 */
fun withdraw(msg: WidgetItemClickEvent, amount: Int? = null) {
    val plr = msg.plr
    val index = msg.index
    when (amount) {
        null -> plr.bank.withdraw(index, plr.bank.computeAmountForIndex(index))
        else -> plr.bank.withdraw(index, amount)
    }
}


/**
 * Withdraw items as noted/unnoted.
 */
button(5387) { setWithdrawMode(plr, false) }

button(5386) { setWithdrawMode(plr, true) }

/**
 * Deposit the whole inventory or everything worn, from the buttons the client draws on the bank.
 */
button(Banking.DEPOSIT_INVENTORY_BUTTON) {
    if (plr.bank.isOpen) plr.bank.depositInventory()
}

button(Banking.DEPOSIT_EQUIPMENT_BUTTON) {
    if (plr.bank.isOpen) plr.bank.depositEquipment()
}

/**
 * Withdraw/deposit 1.
 */
on(WidgetItemFirstClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then { deposit(this, 1) }

on(WidgetItemFirstClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then { withdraw(this, 1) }

/**
 * Withdraw/deposit 5.
 */
on(WidgetItemSecondClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then { deposit(this, 5) }

on(WidgetItemSecondClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then { withdraw(this, 5) }

/**
 * Withdraw/deposit 10.
 */
on(WidgetItemThirdClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then { deposit(this, 10) }

on(WidgetItemThirdClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then { withdraw(this, 10) }

/**
 * Withdraw/deposit all.
 */
on(WidgetItemFourthClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then { deposit(this) }

on(WidgetItemFourthClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then { withdraw(this) }

/**
 * Withdraw/deposit (x).
 */
on(WidgetItemFifthClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then {
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) = deposit(this@then, value)
        })
    }

on(WidgetItemFifthClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then {
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) = withdraw(this@then, value)
        })
    }