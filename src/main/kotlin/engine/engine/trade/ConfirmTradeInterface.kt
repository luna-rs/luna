package engine.trade

import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.economy.CompletedTradeData
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.InventoryOverlayInterface
import io.luna.util.NumberUtils
import java.text.NumberFormat
import java.util.*

/**
 * An [InventoryOverlayInterface] implementation representing the confirmation trading screen.
 *
 * @author lare96
 */
class ConfirmTradeInterface(val offer: OfferTradeInterface) : InventoryOverlayInterface(3443, 3213) {

    companion object {

        /**
         * The number formatter.
         */
        val FORMATTER = NumberFormat.getInstance(Locale.CANADA)
    }

    /**
     * The player being traded with.
     */
    private val other = offer.other

    /**
     * The items being traded.
     */
    private val tradingItems = offer.items

    /**
     * The trading player's confirm instance (load lazily so its not initialized in
     * the constructor).
     */
    private val confirm by lazyVal {
        other.overlays[ConfirmTradeInterface::class]!!
    }

    /**
     * If the "Accept" button has been clicked.
     */
    internal var accepted = false
        private set

    /**
     * If the trade has been completed.
     */
    var completed = false
        private set


    override fun onOpen(plr: Player) {

        // Display item names on confirmation screens.
        val itemText = computeItemsText()
        plr.sendText(itemText, 3557)
        other.sendText(itemText, 3558)

        // Display total value.
        val totalValue = NumberUtils.formatPrice(offer.displayedItems.filterNotNull().sumOf { world.economy.getTotalPrice(it) })
        val text = "Total value ~ $totalValue"
        plr.sendText(text, 3533)
        other.sendText(text, 3534)
    }

    override fun onClose(plr: Player) {
        if (!completed) {
            // Interface closed when trade wasn't finished yet, decline.
            offer.completed = false
            offer.otherOffer.completed = false
            offer.onClose(plr)
        } else {
            // Trade completed successfully!
            plr.tradingWith = -1
        }
    }

    /**
     * Invoked when [plr] clicks the "Accept" button on the confirmation screen.
     */
    fun accept(plr: Player) {
        if (accepted || completed) {
            return
        }
        if (plr.isEventBot || other.isEventBot) {
            plr.overlays.closeWindows()
            return
        }

        val allowed = try {
            offer.nativeTradeAllowed() && confirm.offer.nativeTradeAllowed()
        } catch (error: Exception) {
            plr.overlays.closeWindows()
            throw error
        }
        if (!allowed) {
            if (!offer.keepOpenOnRejection && !confirm.offer.keepOpenOnRejection) plr.overlays.closeWindows()
            return
        }

        if (confirm.accepted) {
            val playerDelivery = offer.itemsForDelivery(confirm.offer)
            val otherDelivery = confirm.offer.itemsForDelivery(offer)
            if (playerDelivery == null || otherDelivery == null) {
                plr.overlays.closeWindows()
                return
            }
            val otherItems = TradeItemContainer()
            val plrItems = TradeItemContainer()
            otherItems.addAll(otherDelivery)
            plrItems.addAll(playerDelivery)
            val plrInventory = plr.inventory.afterReceiving(otherItems)
            val otherInventory = other.inventory.afterReceiving(plrItems)
            if (plrInventory == null || otherInventory == null) {
                plr.sendMessage("There is not enough inventory space to complete the trade.")
                other.sendMessage("There is not enough inventory space to complete the trade.")
                plr.overlays.closeWindows()
                return
            }

            val plrReaction = WantedTradeReaction.capture(plr, tradingItems)
            val otherReaction = WantedTradeReaction.capture(other, confirm.tradingItems)
            if (plrItems.size() > 0 || otherItems.size() > 0) {
                try {
                    val plrSnapshot = plr.createSaveData()?.apply {
                        saveInventory(plr.inventory, plrInventory)
                        offer.projectNativeTrade(this)
                    }
                    val otherSnapshot = other.createSaveData()?.apply {
                        saveInventory(other.inventory, otherInventory)
                        confirm.offer.projectNativeTrade(this)
                    }
                    plr.world.persistenceService.journalTrade(plrSnapshot, otherSnapshot)
                } catch (error: Exception) {
                    plr.overlays.closeWindows()
                    throw error
                }
            }
            completed = true
            confirm.completed = true

            try {
                plr.inventory.replaceContents(plrInventory, other.inventory, otherInventory)
                confirm.tradingItems.clear()
                tradingItems.clear()
                try {
                    offer.settleNativeTrade()
                } finally {
                    confirm.offer.settleNativeTrade()
                }
                plrReaction?.complete()
                otherReaction?.complete()
            } finally {
                plr.overlays.closeWindows()
                other.overlays.closeWindows()
            }

            // The economy service bounds repeated trader-pair observations before moving guide prices.
            if (offer.samplesMarketPrices && confirm.offer.samplesMarketPrices) {
                world.economy.addTrade(CompletedTradeData(plr.username,
                                                          other.username,
                                                          otherItems,
                                                          plrItems))
            }
        } else {
            accepted = true
            plr.sendText("Waiting for other player...", 3535)
            other.sendText("Other player has accepted.", 3535)
        }
    }

    /**
     * Returns the text of the items that will be displayed on confirmation screens.
     */
    private fun computeItemsText(): String {
        val displayed = offer.displayedItems.filterNotNull()
        if (displayed.isEmpty()) {
            // Size is 0, lookup not needed.
            return "Absolutely nothing!"
        }

        // Otherwise, iterate through items.
        val text = StringBuilder(displayed.size * 16 + 3)
        for (item in displayed) {
            if (text.isNotEmpty()) {
                // Newline if we're not on the first item.
                text.append("\\n")
            }

            // Append name and amount to the builder.
            text.append(item.itemDef.name)
            if (item.itemDef.isStackable) {
                val amountText = computeAmountText(item.amount)
                text.append(' ')
                    .append('x')
                    .append(' ')
                    .append(amountText)
            }
        }
        return text.toString()
    }

    /**
     * Returns [amount] as a String that will be displayed alongside item names.
     */
    private fun computeAmountText(amount: Int): String {
        val sb = StringBuilder(if (amount < 1_000) 6 else 36)
        return when {
            amount in 1_000 until 1_000_000 -> {
                sb.append("@cya@")
                    .append(amount / 1_000)
                    .append("K @whi@")
                    .append('(')
                    .append(FORMATTER.format(amount))
                    .append(')')
                    .toString()
            }

            amount >= 1_000_000 -> {
                sb.append("@gre@")
                    .append(amount / 1_000_000)
                    .append(' ')
                    .append("million @whi@")
                    .append('(')
                    .append(FORMATTER.format(amount))
                    .append(')').toString()
            }

            else -> sb.append(amount).toString()
        }
    }
}
