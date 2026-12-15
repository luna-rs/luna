package engine.bank

import api.predef.*
import io.luna.game.event.impl.WidgetItemClickEvent
import io.luna.game.event.impl.WidgetItemClickEvent.*
import io.luna.game.model.item.Bank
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
 * Withdraw an item. The client names the item it showed in the slot, so a stack that moved up since the click (another
 * withdrawal closed a gap before it) is still found; a slot whose item left the bank is left alone.
 */
fun withdraw(msg: WidgetItemClickEvent, amount: Int? = null) {
    val plr = msg.plr
    val index = plr.bank.slotOf(msg.index, msg.itemId)
    if (index == -1) {
        return
    }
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
 * The client draws the bank tabs and says so after login; new items go to the tab the player looks at.
 */
button(Banking.BANK_LAYOUT_CLIENT_BUTTON) { plr.bank.setLayoutClient() }

for (tab in 0..Bank.MAX_TABS) {
    button(Banking.VIEW_TAB_BUTTON + tab) {
        if (plr.bank.isOpen) plr.bank.setViewTab(tab)
    }
}

/**
 * Placeholders: the switch beside the withdraw mode buttons, and its "Release placeholders" option.
 */
button(Banking.TOGGLE_PLACEHOLDERS_BUTTON) {
    if (plr.bank.isOpen) plr.bank.togglePlaceholders()
}

button(Banking.RELEASE_PLACEHOLDERS_BUTTON) {
    if (plr.bank.isOpen) {
        val released = plr.bank.releasePlaceholders()
        plr.sendMessage(if (released == 0) "You have no placeholders to release." else
                            "You release $released placeholder${if (released == 1) "" else "s"}.")
    }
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