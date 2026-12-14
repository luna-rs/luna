package game.player.command

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import engine.player.punishment.PunishmentHandler
import io.luna.game.model.mob.Player
import io.luna.util.logging.LoggingSettings.FileOutputType
import java.time.Instant

/**
 * How many times staff have warned this player.
 */
private var Player.warnings by Attr.int().persist("staff_warnings")

/**
 * Describes a mute or ban that ends at [until]: permanent, a date, or none when it is `null` or past.
 */
fun describe(until: Instant?): String = when {
    until == null || !until.isAfter(Instant.now()) -> "no"
    PunishmentHandler.isPermanent(until) -> "permanently"
    else -> "until ${PunishmentHandler.FORMATTER.format(until)} UTC"
}

/**
 * Moves you to a player: `::teleto <player>`.
 */
cmd("teleto", RIGHTS_MOD) {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::teleto <player>")
        return@cmd
    }
    val target = CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    when {
        target == plr -> plr.sendMessage("You are already here.")
        plr.dynamicMap != null || target.dynamicMap != null ->
            plr.sendMessage("You can't move into or out of an instance.")
        else -> {
            plr.move(target.position)
            plr.sendMessage("You moved to ${target.username}.")
        }
    }
}

/**
 * Shows a player's mute, ban and jail state and how many warnings they have: `::punishments <player>`. Offline
 * players are read from their save, which has no jail or warning details.
 */
cmd("punishments", RIGHTS_MOD) {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::punishments <player>")
        return@cmd
    }
    val name = CommandInput.username(getInputFrom(0))
    val target = world.getPlayer(name).orElse(null)
    if (target != null) {
        val jailedUntil = Jail.releaseTime(target)
        val jail = when (jailedUntil) {
            null -> "no"
            Jail.INDEFINITE -> "until released by staff"
            else -> "for ${CommandInput.duration(jailedUntil - System.currentTimeMillis())}"
        }
        plr.sendMessage("Punishments of ${target.username} (online):")
        plr.sendMessage("Muted: ${describe(target.unmuteInstant)}. Jailed: $jail.")
        plr.sendMessage("Warnings: ${target.warnings}.")
        return@cmd
    }
    world.persistenceService.load(name).whenCompleteAsync({ data, error ->
        when {
            error != null -> plr.sendMessage("The save of '$name' could not be read.")
            data == null -> plr.sendMessage("There is no player called '$name'.")
            else -> {
                plr.sendMessage("Punishments of $name (offline):")
                plr.sendMessage("Muted: ${describe(data.unmuteInstant)}.")
                plr.sendMessage("Banned: ${describe(data.unbanInstant)}.")
            }
        }
    }, gameService.gameExecutor)
}

/**
 * The longest warning reason that fits on one chatbox line.
 */
val MAX_REASON_LENGTH = 70

/**
 * Warns a player and records it: `::warn <player> <reason>`. The player is one word, with `_` for spaces, and the
 * reason keeps the case it was typed in.
 */
cmd("warn", RIGHTS_MOD) {
    val parts = args.filter { it.isNotBlank() }
    if (parts.size < 2) {
        plr.sendMessage("Usage: ::warn <player> <reason>")
        return@cmd
    }
    val target = CommandInput.online(plr, parts[0]) ?: return@cmd
    if (target == plr || target.isBot || !StaffTools.outranks(plr.rights, target.rights)) {
        plr.sendMessage("You can't warn ${target.username}.")
        return@cmd
    }
    val reason = parts.drop(1).joinToString(" ")
    if (reason.length > MAX_REASON_LENGTH) {
        plr.sendMessage("Keep the reason to $MAX_REASON_LENGTH characters.")
        return@cmd
    }
    target.warnings++
    target.sendMessage("@red@You have been warned by ${plr.username}:")
    target.sendMessage("@red@$reason")
    target.newDialogue().text("${plr.username} has warned you: $reason").open()
    plr.sendMessage("You warned ${target.username}. Warnings so far: ${target.warnings}.")
    FileOutputType.PUNISHMENT.logger.log(FileOutputType.PUNISHMENT.level, "Staff member {} has warned {}: {}",
                                         plr.username, target.username, reason)
}

/**
 * Lists the staff who are online: `::staff`.
 */
cmd("staff", RIGHTS_MOD) {
    val staff = world.players.filter { !it.isBot && it.rights >= RIGHTS_MOD }.sortedByDescending { it.rights }
    plr.sendMessage("Staff online: ${staff.size}")
    for (next in staff) {
        plr.sendMessage("${next.username} (${next.rights.formattedName})")
    }
}
