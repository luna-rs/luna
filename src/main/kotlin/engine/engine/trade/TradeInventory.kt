package engine.trade

import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.persistence.PlayerData

/**
 * Prepares the exact inventory after receiving every item, or returns null when the whole offer cannot fit.
 */
internal fun ItemContainer.afterReceiving(items: Iterable<Item?>): ItemContainer? {
    val result = ItemContainer(capacity(), policy, primaryWidget)
    result.replaceContents(this)
    for (item in items) {
        if (item != null && (!result.hasSpaceFor(item) || !result.add(item))) {
            return null
        }
    }
    return result
}

/**
 * Records a prepared inventory and the same weight change used by the inventory listener.
 */
internal fun PlayerData.saveInventory(current: ItemContainer, result: ItemContainer) {
    inventory = result.save()
    var weightChange = 0.0
    for (slot in 0 until current.capacity()) {
        weightChange += (result.get(slot)?.itemDef?.weight ?: 0.0) - (current.get(slot)?.itemDef?.weight ?: 0.0)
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
        val refunded = checkNotNull(player.inventory.afterReceiving(offer.items)) {
            "The trade offer cannot be returned to ${player.username}'s inventory for saving."
        }
        snapshot.saveInventory(player.inventory, refunded)
    }
    return snapshot
}
