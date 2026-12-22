package engine.player.chat


import api.predef.*
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.PrivacyListChangeEvent.*
import io.luna.game.event.impl.PrivacyModeChangedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerPrivacy
import io.luna.game.model.mob.PlayerPrivacy.PrivacyMode
import io.luna.net.msg.out.FriendsListStatusMessageWriter
import io.luna.net.msg.out.UpdateFriendsListMessageWriter
import io.luna.net.msg.out.UpdateIgnoreListMessageWriter

/**
 * Sends a single friend list update to [receiver] about [subject].
 *
 * @param receiver The player whose friends list should update.
 * @param subject The friend whose online status changed.
 * @param visible Optional explicit visibility override. If `null`, computed automatically.
 */
fun updateFriendOnlineStatus(receiver: Player, subject: Player, visible: Boolean? = null) {
    val msg = UpdateFriendsListMessageWriter(subject.usernameHash, visible ?: PlayerPrivacy.isVisibleTo(receiver, subject))
    receiver.queue(msg)
}

/**
 * Broadcasts the current online status of [subject] to everyone who has them added.
 */
fun broadcastOnlineStatus(subject: Player, visible: Boolean? = null) {
    for (viewer in world.players) {
        if (viewer.friends.contains(subject.usernameHash)) {
            updateFriendOnlineStatus(viewer, subject, visible)
        }
    }
}

/**
 * Updates [plr]'s ignore list snapshot on login.
 */
fun updateIgnoreListForSelf(plr: Player) {
    plr.queue(UpdateIgnoreListMessageWriter())
}

/**
 * Adds [name] to [plr]'s friend list and syncs visibility changes.
 */
on(AddFriendEvent::class, EventPriority.HIGH) {
    when {
        plr.friends.size >= 200 -> plr.sendMessage("Your friends list is full.")
        plr.friends.add(name) -> {
            val friendOpt = world.getPlayer(name)
            if (friendOpt.isEmpty) {
                plr.queue(UpdateFriendsListMessageWriter(name, false))
            } else {
                val friend = friendOpt.get()
                updateFriendOnlineStatus(plr, friend)
                if (friend.friends.contains(plr.usernameHash)) {
                    updateFriendOnlineStatus(friend, plr)
                }
            }
        }

        else -> plr.sendMessage("They are already on your friends list.")
    }
}

/**
 * Removes [name] from [plr]'s friends list and updates visibility accordingly.
 */
on(RemoveFriendEvent::class, EventPriority.HIGH) {
    if (plr.friends.remove(name)) {
        // The client puts whoever it is told about on the list, so only those who have the player hear of it.
        world.getPlayer(name).filter { it.friends.contains(plr.usernameHash) }
            .ifPresent { updateFriendOnlineStatus(it, plr) }
    } else {
        plr.sendMessage("They are not on your friends list.")
    }
}

/**
 * Adds [name] to [plr]'s ignore list, updating both lists as needed.
 */
on(AddIgnoreEvent::class, EventPriority.HIGH) {
    when {
        plr.ignores.size >= 100 -> plr.sendMessage("Your ignore list is full.")
        plr.ignores.add(name) -> {
            world.getPlayer(name)
                .filter { it.friends.contains(plr.usernameHash) }
                .ifPresent { updateFriendOnlineStatus(it, plr, false) }
            updateIgnoreListForSelf(plr)
        }

        else -> plr.sendMessage("They are already on your ignore list.")
    }
}

/**
 * Removes [name] from [plr]'s ignore list, updating visibility appropriately.
 */
on(RemoveIgnoreEvent::class, EventPriority.HIGH) {
    if (plr.ignores.remove(name)) {
        updateIgnoreListForSelf(plr)
        world.getPlayer(name).ifPresent { updateFriendOnlineStatus(it, plr) }
    } else {
        plr.sendMessage("They are not on your ignore list.")
    }
}

on(LogoutEvent::class) {
    // Force everyone to see us offline.
    if (plr.privacyOptions.privateChat != PrivacyMode.OFF) {
        broadcastOnlineStatus(plr, false)
    }
}

on(LoginEvent::class) {
    plr.queue(FriendsListStatusMessageWriter(2))
    PlayerPrivacy.sendFriendsList(plr)
    broadcastOnlineStatus(plr)
    updateIgnoreListForSelf(plr)
}

on(PrivacyModeChangedEvent::class) {
    broadcastOnlineStatus(plr)
}
