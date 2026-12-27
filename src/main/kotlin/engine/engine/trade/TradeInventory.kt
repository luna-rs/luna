package engine.trade

import api.attr.Attr
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.WeightListener.inventoryWeight
import io.luna.game.model.mob.Player
import io.luna.game.persistence.PlayerData

private val tradeRefund = Attr.string().persist("pending_trade_refund")

/**
 * Prepares the exact inventory after receiving every item, or returns null when the whole offer cannot fit.
 */
internal fun ItemContainer.afterReceiving(items: Iterable<Item?>): ItemContainer? {
    val result = workingCopy()
    for (item in items) {
        if (item != null && !result.addExactly(item)) {
            return null
        }
    }
    return result
}

private fun Player.pendingTradeRefund(): List<Item> =
    attributes()[tradeRefund].split(';').filter { it.isNotEmpty() }.map { record ->
        Item(record.substringBefore(':').toInt(), record.substringAfter(':').toInt())
    }

private fun List<Item>.encodeTradeRefund(): String = joinToString(";") { "${it.id}:${it.amount}" }

private fun ItemContainer.receiveRefund(items: Iterable<Item>, unnote: Boolean = false): List<Item> = items.mapNotNull { item ->
    val deposit = if (unnote) item.withId(item.itemDef.unnotedId.orElse(item.id)) else item
    val count = computeAddableAmount(deposit)
    if (count == 0 || !addExactly(deposit.withAmount(count))) return@mapNotNull item
    if (count < item.amount) item.withAmount(item.amount - count) else null
}

/**
 * Cancels an offer by returning what fits and recording the remainder on its owner's account.
 */
internal fun refundOffer(player: Player, offer: ItemContainer) {
    val inventory = player.inventory.workingCopy()
    val pending = player.pendingTradeRefund() + inventory.receiveRefund(offer.filterNotNull())
    player.attributes()[tradeRefund] = pending.encodeTradeRefund()
    player.inventory.replaceContents(inventory, offer, ItemContainer(offer.capacity(), offer.policy, offer.primaryWidget))
    if (pending.isNotEmpty()) {
        player.sendMessage("Some items did not fit. Open your bank to collect the rest of your trade refund.")
    }
}

/**
 * Claims a retained refund at login or when the owner opens their bank.
 */
fun claimTradeRefund(player: Player, atBank: Boolean) {
    val pending = player.pendingTradeRefund()
    if (pending.isEmpty()) return
    val inventory = player.inventory.workingCopy()
    var remaining = inventory.receiveRefund(pending)
    val bank = if (atBank && remaining.isNotEmpty()) player.bank.workingCopy() else null
    if (bank != null) remaining = bank.receiveRefund(remaining, unnote = true)
    player.attributes()[tradeRefund] = remaining.encodeTradeRefund()
    if (bank != null) player.inventory.replaceContents(inventory, player.bank, bank)
    else player.inventory.replaceContents(inventory)
    if (remaining.isNotEmpty()) {
        player.sendMessage("Make room in your inventory or bank, then open your bank to collect your trade refund.")
    }
}

/**
 * Records a prepared inventory and the same weight change used by the inventory listener.
 */
internal fun PlayerData.saveInventory(current: ItemContainer, result: ItemContainer) {
    inventory = result.save()
    var weightChange = 0.0
    for (slot in 0 until current.capacity()) {
        weightChange += inventoryWeight(result.get(slot)) - inventoryWeight(current.get(slot))
    }
    weight += weightChange
}

/**
 * Saves an open trade as though the owner cancelled it. A live-state snapshot used by an online transform still
 * reflects the inventory with the offer held separately.
 */
fun snapshotForPersistence(player: Player): PlayerData? {
    val snapshot = player.createSaveData() ?: return null
    val overlays = player.overlays
    if (!overlays.hasWindow()) {
        return snapshot
    }
    val confirmation = overlays.getOverlay(ConfirmTradeInterface::class.java)
    val offer = if (confirmation != null) {
        confirmation.offer.takeUnless { confirmation.completed }
    } else {
        overlays.getOverlay(OfferTradeInterface::class.java)
    }
    if (offer != null && offer.items.size() > 0) {
        val refunded = player.inventory.workingCopy()
        val pending = player.pendingTradeRefund() + refunded.receiveRefund(offer.items.filterNotNull())
        snapshot.saveInventory(player.inventory, refunded)
        snapshot.setAttribute(tradeRefund, pending.encodeTradeRefund())
    }
    return snapshot
}
