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
 * Sets the rearrange mode (insert or swap) if the banking interface is open. The client has already switched it.
 */
fun setInsertMode(plr: Player, insert: Boolean) {
    if (plr.bank.isOpen) {
        plr.varpManager.setAndSendValue(PersistentVarp.BANK_INSERT_MODE, if (insert) 1 else 0)
    }
}

/**
 * Deposit an item.
 */
fun deposit(msg: WidgetItemClickEvent, amount: Int? = null) {
    val inv = msg.plr.inventory
    val bank = msg.plr.bank
    BankAmounts.drop(msg.plr)
    if (!bank.isOpen || !inv.contains(msg.index, msg.itemId)) return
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
    BankAmounts.drop(plr)
    if (!plr.bank.isOpen) return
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
 * Adds up to [amount] bank fillers for [plr], saying so when the bank had room for fewer.
 */
fun addFillers(plr: Player, amount: Int) {
    if (amount < 1) {
        return
    }
    val added = plr.bank.addFillers(amount)
    if (added == 0) {
        plr.sendMessage("Your bank has no room for a bank filler.")
    } else if (added < amount) {
        plr.sendMessage("Your bank only had room for $added more bank filler${if (added == 1) "" else "s"}.")
    }
}

/**
 * Withdraw items as noted/unnoted.
 */
button(5387) { setWithdrawMode(plr, false) }

button(5386) { setWithdrawMode(plr, true) }

/**
 * Rearrange items by swapping or inserting.
 */
button(Banking.SWAP_MODE_BUTTON) { setInsertMode(plr, false) }

button(Banking.INSERT_MODE_BUTTON) { setInsertMode(plr, true) }

/**
 * The amount the X option of the next bank item click takes, from the client's "<n>" and "All but 1" rows.
 */
button(Banking.LAST_X_BUTTON) {
    if (plr.bank.isOpen) BankAmounts.pick(plr, BankAmounts.Amount.LAST_X)
}

button(Banking.ALL_BUT_ONE_BUTTON) {
    if (plr.bank.isOpen) BankAmounts.pick(plr, BankAmounts.Amount.ALL_BUT_ONE)
}

/**
 * The quantity buttons the client draws on the bank: which amount a left click on an item moves.
 */
for (quantity in BankAmounts.Quantity.ALL_QUANTITIES) {
    button(Banking.QUANTITY_BUTTON + quantity.ordinal) {
        if (plr.bank.isOpen) {
            BankAmounts.chooseQuantity(plr, quantity)
        } else {
            plr.varpManager.sendValue(PersistentVarp.BANK_QUANTITY)
        }
    }
}

button(Banking.SET_CUSTOM_QUANTITY_BUTTON) {
    if (plr.bank.isOpen) BankAmounts.askCustomQuantity(plr)
}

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
 * Bank fillers, from the placeholder button's rows: add 1, 5, 10 or X to the tab shown, or clear them all.
 */
for ((offset, amount) in Banking.FILL_AMOUNTS.withIndex()) {
    button(Banking.FILL_BUTTON + offset) {
        if (plr.bank.isOpen) addFillers(plr, amount)
    }
}

button(Banking.FILL_BUTTON + Banking.FILL_AMOUNTS.size) {
    if (plr.bank.isOpen) {
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) {
                if (player.bank.isOpen) addFillers(player, value)
            }
        })
    }
}

button(Banking.CLEAR_FILLERS_BUTTON) {
    if (plr.bank.isOpen) {
        val cleared = plr.bank.clearFillers()
        plr.sendMessage(if (cleared == 0) "You have no bank fillers to clear." else
                            "You clear $cleared bank filler${if (cleared == 1) "" else "s"}.")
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
 * Withdraw/deposit (x): the amount picked by the button sent just before, or the amount the player enters, which is
 * kept as the last X.
 */
on(WidgetItemFifthClickEvent::class)
    .filter { widgetId == 5064 && plr.bank.isOpen }
    .then {
        val picked = BankAmounts.take(plr, plr.inventory.computeAmountForId(itemId))
        if (picked != null) {
            deposit(this, picked)
            return@then
        }
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) {
                BankAmounts.rememberX(player, value)
                deposit(this@then, value)
            }
        })
    }

on(WidgetItemFifthClickEvent::class)
    .filter { widgetId == 5382 && plr.bank.isOpen }
    .then {
        val slot = plr.bank.slotOf(index, itemId)
        val picked = BankAmounts.take(plr, if (slot == -1) 0 else plr.bank.computeAmountForIndex(slot))
        if (picked != null) {
            withdraw(this, picked)
            return@then
        }
        plr.overlays.open(object : NumberInput() {
            override fun input(player: Player, value: Int) {
                BankAmounts.rememberX(player, value)
                withdraw(this@then, value)
            }
        })
    }