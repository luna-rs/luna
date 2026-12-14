package game.player.command

import api.predef.*
import game.content.duelArena.DuelController
import io.luna.game.event.impl.LoginEvent
import io.luna.util.logging.LoggingSettings.FileOutputType

/**
 * The longest jail sentence in minutes: one year.
 */
val MAX_MINUTES = 525_600L

/**
 * Jails a player: `::jail <player> [minutes]`. Without minutes they stay in jail until `::unjail`. The player is one
 * word, with `_` for spaces.
 */
cmd("jail", RIGHTS_MOD) {
    val parts = args.filter { it.isNotBlank() }
    val minutes = if (parts.size == 2) parts[1].toLongOrNull()?.takeIf { it in 1..MAX_MINUTES } else null
    if (parts.isEmpty() || parts.size > 2 || parts.size == 2 && minutes == null) {
        plr.sendMessage("Usage: ::jail <player> [minutes], with minutes from 1 to $MAX_MINUTES.")
        return@cmd
    }
    val target = CommandInput.online(plr, parts[0]) ?: return@cmd
    when {
        target == plr || !StaffTools.outranks(plr.rights, target.rights) ->
            plr.sendMessage("You can't jail ${target.username}.")
        target.isBot -> plr.sendMessage("Bots can't be jailed.")
        Jail.isJailed(target) -> plr.sendMessage("${target.username} is already in jail. Use ::unjail first.")
        target.controllers.primary is DuelController -> plr.sendMessage("${target.username} is in a duel.")
        else -> {
            val until = if (minutes == null) Jail.INDEFINITE else System.currentTimeMillis() + minutes * 60_000
            val length = if (minutes == null) "until a staff member releases them" else
                "for ${CommandInput.duration(minutes * 60_000)}"
            Jail.jail(target, until)
            target.sendMessage("@red@You have been jailed by ${plr.username} " +
                                   if (minutes == null) "until a staff member releases you." else "$length.")
            plr.sendMessage("You jailed ${target.username} $length.")
            FileOutputType.PUNISHMENT.logger.log(FileOutputType.PUNISHMENT.level, "Staff member {} has jailed {} {}.",
                                                 plr.username, target.username, length)
        }
    }
}

/**
 * Releases a jailed player: `::unjail <player>`.
 */
cmd("unjail", RIGHTS_MOD) {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::unjail <player>")
        return@cmd
    }
    val target = CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    when {
        target == plr || !StaffTools.outranks(plr.rights, target.rights) -> {
            plr.sendMessage("You can't release ${target.username}.")
            return@cmd
        }
        !Jail.isJailed(target) -> {
            plr.sendMessage("${target.username} is not in jail.")
            return@cmd
        }
    }
    Jail.unjail(target)
    plr.sendMessage("You released ${target.username} from jail.")
    FileOutputType.PUNISHMENT.logger.log(FileOutputType.PUNISHMENT.level, "Staff member {} has released {} from jail.",
                                         plr.username, target.username)
}

/**
 * Keeps jailed players in jail when they log back in.
 */
on(LoginEvent::class) { Jail.onLogin(plr) }
