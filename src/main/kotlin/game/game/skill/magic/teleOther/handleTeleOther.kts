package game.skill.magic.teleOther

import api.predef.*
import api.predef.ext.*
import game.player.Messages
import game.skill.magic.Magic
import game.skill.magic.teleOther.TeleOtherAction.Companion.teleOtherRequests
import io.luna.Luna
import io.luna.game.event.impl.UseSpellEvent.MagicOnPlayerEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.Spellbook
import java.util.concurrent.TimeUnit

/**
 * Opens the [TeleOtherInterface] for the [target].
 */
fun open(source: Player, target: Player, type: TeleOtherType) {
    if (!TeleOtherAction.canReach(source, target)) return
    val cutoff = System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(Luna.settings().skills().teleOtherThrottleSeconds().toLong())
    source.teleOtherRequests.entries.removeIf { it.value <= cutoff }
    if (target.overlays.hasWindow()) {
        source.sendMessage(Messages.busy(target))
        return
    }
    if (target.isEventBot || target.varpManager.getValue(PersistentVarp.ACCEPT_AID) == 0) {
        source.sendMessage("This player has accept aid turned off.")
        return
    }
    if (source.teleOtherRequests.size >= 5) {
        source.sendMessage("You have sent teleother requests to too many different people recently.")
        return
    }
    val timestamp = source.teleOtherRequests[target.usernameHash]
    if (timestamp != null) {
        val elapsed = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - timestamp)
        if (elapsed < Luna.settings().skills().teleOtherThrottleSeconds()) {
            source.sendMessage("You have already recently sent a teleother request to this person.")
            return
        }
    }
    if (!TeleOtherAction.canTeleport(source, target, type)) {
        return
    }
    if (Magic.checkRequirements(source, type.level, type.requirements, spellbook = Spellbook.REGULAR) != null) {
        source.teleOtherRequests[target.usernameHash] = System.currentTimeMillis()
        target.overlays.open(TeleOtherInterface(source, target, type))
        target.walking.clear()
    }
}

/**
 * Attempts to teleport [target] to the destination when accept is clicked.
 */
fun clickAccept(target: Player) {
    val openInterface = target.overlays[TeleOtherInterface::class]
    if (openInterface != null) {
        target.overlays.closeWindows()

        val source = openInterface.source
        val requested = source.teleOtherRequests.remove(target.usernameHash) ?: return
        val elapsed = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - requested)
        if (elapsed >= Luna.settings().skills().teleOtherThrottleSeconds() ||
            !TeleOtherAction.canReach(source, target)) {
            source.sendMessage("You are too far away from ${target.username} to teleport them.")
            target.sendMessage("You are too far away from ${source.username} to be teleported.")
            return
        }
        source.submitAction(TeleOtherAction(source, target, openInterface.type))
    }
}

/**
 * Declines the teleother request and notifies the sender.
 */
fun clickDecline(target: Player) {
    val teleInterface = target.overlays[TeleOtherInterface::class]
    if (teleInterface != null) {
        target.overlays.closeWindows()
        teleInterface.source.sendMessage("${target.username} has declined your teleother request.")
        target.sendMessage("You have declined ${teleInterface.source.username}'s teleother request.")
    }
}


/* Interactions for teleother spellbook actions and interface buttons. */
on(MagicOnPlayerEvent::class, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF).filter { spellId == 12425 }
    .then { open(plr, targetPlr, TeleOtherType.LUMBRIDGE) }
on(MagicOnPlayerEvent::class, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF).filter { spellId == 12435 }
    .then { open(plr, targetPlr, TeleOtherType.FALADOR) }
on(MagicOnPlayerEvent::class, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF).filter { spellId == 12455 }
    .then { open(plr, targetPlr, TeleOtherType.CAMELOT) }


// Accept
button(12566) { clickAccept(plr) }

// Decline
button(12568) { clickDecline(plr) }
