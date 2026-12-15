
package engine.bot.gear

import api.attr.Attr
import com.google.common.collect.HashMultiset
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemTracker
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot

/**
 * Tracks item ownership across a player's observed item containers.
 *
 * Updates [Player.itemTracker] as items are added to or removed from containers such as the inventory,
 * equipment, and bank. This provides a centralized record of owned item quantities without repeatedly scanning
 * individual containers.
 *
 * @param plr The player whose item containers are being observed.
 * @author lare96
 */
class BotItemTracker(val plr: Player) : ItemTracker() {

    companion object {

        /**
         * The total quantity of each item owned by this player.
         *
         * Stored as a multiset mapping item ids to their accumulated quantities across all tracked containers.
         * Each player maintains their own instance through the attribute system.
         */
        val Player.itemTracker by Attr.obj { HashMultiset.create<Int>() }

        /**
         * Invalidates derived ownership indexes only when observed container quantities change.
         */
        var Bot.itemOwnershipRevision by Attr.long()
            private set
    }

    override fun add(newItem: Item) {
        if (newItem.amount <= 0) return
        val tracker = plr.itemTracker
        // A total across containers can pass Int.MAX_VALUE, and the multiset throws past it.
        val added = minOf(newItem.amount, Int.MAX_VALUE - tracker.count(newItem.id))
        if (added > 0) tracker.add(newItem.id, added)
        if (plr is Bot) plr.itemOwnershipRevision++
    }

    override fun remove(oldItem: Item) {
        if (oldItem.amount <= 0) return
        plr.itemTracker.remove(oldItem.id, oldItem.amount)
        if (plr is Bot) plr.itemOwnershipRevision++
    }
}
