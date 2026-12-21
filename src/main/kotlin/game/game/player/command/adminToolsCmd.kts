package game.player.command

import api.predef.*
import game.content.duelArena.DuelController
import io.luna.game.model.WorldYell
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import java.time.Instant

/**
 * Brings a player to you: `::teletome <player>`.
 */
cmd("teletome", RIGHTS_ADMIN) {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::teletome <player>")
        return@cmd
    }
    val target = CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    when {
        target == plr -> plr.sendMessage("You are already here.")
        !StaffTools.outranks(plr.rights, target.rights) -> plr.sendMessage("You can't move ${target.username}.")
        Jail.isJailed(target) -> plr.sendMessage("${target.username} is in jail. Use ::unjail first.")
        target.controllers.primary is DuelController -> plr.sendMessage("${target.username} is in a duel.")
        plr.dynamicMap != null || target.dynamicMap != null ->
            plr.sendMessage("You can't move players into or out of an instance.")
        else -> {
            target.move(plr.position)
            target.sendMessage("You have been moved to ${plr.username}.")
            plr.sendMessage("You moved ${target.username} to you.")
        }
    }
}

/**
 * Gives a player an item: `::give <player> <item> [amount]`. The player is one word, with `_` for spaces. The item is
 * an id or a name, and the amount may be written as `10k` or `5m`. Items that do not fit go to the bank, then the
 * floor.
 */
cmd("give", RIGHTS_ADMIN) {
    val parts = args.filter { it.isNotBlank() }
    if (parts.size < 2) {
        plr.sendMessage("Usage: ::give <player> <item> [amount]")
        return@cmd
    }
    val target = CommandInput.online(plr, parts[0]) ?: return@cmd
    val (itemText, amount) = CommandInput.itemAndAmount(parts.drop(1))
    val id = CommandInput.item(itemText)
    if (id == null) {
        plr.sendMessage(CommandInput.unknownItem(itemText))
        return@cmd
    }
    val item = Item(id, amount ?: 1)
    target.giveItem(item)
    plr.sendMessage("You gave ${target.username} ${item.itemDef.name} x${"%,d".format(item.amount)}.")
    if (target != plr) {
        target.sendMessage("${plr.username} gave you ${item.itemDef.name} x${"%,d".format(item.amount)}.")
    }
}

/**
 * Restores hitpoints, prayer, drained skills, run energy and special attack energy, and cures poison:
 * `::heal [player]`.
 */
cmd("heal", RIGHTS_ADMIN) {
    val target = if (args.isEmpty()) plr else CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    if (!target.isAlive) {
        plr.sendMessage("${target.username} is dying and can't be healed.")
        return@cmd
    }
    StaffTools.heal(target)
    if (target == plr) {
        plr.sendMessage("You have been healed.")
    } else {
        plr.sendMessage("You healed ${target.username}.")
        target.sendMessage("You have been healed by ${plr.username}.")
    }
}

/**
 * Fills run energy: `::energy [player]`. Staff who can use this never run out of it themselves.
 */
cmd("energy", RIGHTS_ADMIN) {
    val target = if (args.isEmpty()) plr else CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    target.runEnergy = 100.0
    if (target == plr) {
        plr.sendMessage("Your run energy is full.")
    } else {
        plr.sendMessage("You filled the run energy of ${target.username}.")
        target.sendMessage("${plr.username} filled your run energy.")
    }
}

/**
 * The longest broadcast that fits on one chatbox line after its prefix.
 */
val MAX_BROADCAST_LENGTH = 60

/**
 * Sends a message to every player: `::broadcast <message>`.
 */
cmd("broadcast", RIGHTS_ADMIN) {
    val text = args.filter { it.isNotBlank() }.joinToString(" ")
    if (!WorldYell.isValid(text) || text.length > MAX_BROADCAST_LENGTH) {
        plr.sendMessage("Usage: ::broadcast <message>, up to $MAX_BROADCAST_LENGTH characters.")
        return@cmd
    }
    for (next in world.players) {
        if (!next.isBot) {
            next.sendMessage("@red@[Broadcast] $text")
        }
    }
}

/**
 * Changes another player's rank: `::setrights <player> <rank>`, where rank is player, mod, admin or dev. The player is
 * one word, with `_` for spaces. See [StaffTools.canChangeRank] for who may change whom.
 */
cmd("setrights", RIGHTS_ADMIN) {
    val parts = args.filter { it.isNotBlank() }
    if (parts.size != 2) {
        plr.sendMessage("Usage: ::setrights <player> <player|mod|admin|dev>")
        return@cmd
    }
    val target = CommandInput.online(plr, parts[0]) ?: return@cmd
    val rank = StaffTools.rank(parts[1])
    when {
        rank == null -> plr.sendMessage("There is no rank called '${parts[1]}'. Use player, mod, admin or dev.")
        target == plr -> plr.sendMessage("You can't change your own rank with this command.")
        target.isBot -> plr.sendMessage("Bots can't be given a rank.")
        target.rights == rank -> plr.sendMessage("${target.username} already has the rank ${rank.formattedName}.")
        !StaffTools.canChangeRank(plr.rights, target.rights, rank) ->
            plr.sendMessage("You can't give ${target.username} the rank ${rank.formattedName}.")
        else -> {
            target.rights = rank
            plr.sendMessage("${target.username} now has the rank ${rank.formattedName}.")
            target.sendMessage("${plr.username} gave you the rank ${rank.formattedName}.")
        }
    }
}

/**
 * Shows or changes how many bots stay online: `::botcount` shows the count, `::botcount <n>` keeps n bots online
 * (logging extra bots out over the next minute), and `::botcount reset` goes back to `bots.base_online_count`.
 */
cmd("botcount", RIGHTS_ADMIN) {
    val schedule = world.botManager.scheduleService
    val online = world.bots.onlineCount
    if (!schedule.isRunning) {
        plr.sendMessage("Bots are off: set bots.base_online_count in luna.jsonc above 0 and restart.")
        return@cmd
    }
    when {
        args.isEmpty() -> {
            val target = schedule.onlineTarget
            plr.sendMessage("Bots online: $online. " + if (target >= 0) "Target set by staff: $target." else
                "Using the configured count.")
        }
        args[0] == "reset" -> {
            schedule.onlineTarget = -1
            plr.sendMessage("The bot count follows luna.jsonc again.")
        }
        else -> {
            val target = args[0].toIntOrNull()
            if (target == null || target < 0 || target > world.players.capacity()) {
                plr.sendMessage("Usage: ::botcount [count|reset]")
                return@cmd
            }
            schedule.onlineTarget = target
            val extra = online - target
            if (extra > 0) {
                val now = Instant.now()
                world.players.filter { it is Bot && !it.isTemporary && !it.isEventBot }.shuffled().take(extra).forEach {
                    schedule.moveLogoutRequest(it.usernameHash) { now }
                    schedule.addLogoutRequest(it.usernameHash, now)
                }
                plr.sendMessage("Keeping $target bots online. $extra bots will log out over the next minute.")
            } else {
                plr.sendMessage("Keeping $target bots online. More log in as their login times come up.")
            }
        }
    }
}
