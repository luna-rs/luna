package game.player.command

import api.bot.isRealBot

import api.bot.zone.Zone
import api.event.Matcher
import api.predef.*
import com.google.common.collect.HashMultimap
import game.player.QuestJournalInterface
import game.player.PasswordChange
import game.skill.magic.Magic.teleport
import game.skill.magic.teleportSpells.TeleportAction.Companion.teleportDelay
import game.skill.magic.teleportSpells.TeleportStyle
import io.luna.game.event.impl.CommandEvent
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.bot.Bot


//todo temporary until ship travel,etc. are added
cmd("piscatoris") {
    if ((plr.isBot || plr.rights >= RIGHTS_ADMIN) && !plr.status.isTeleBlocked() && plr.teleportDelay.ready(2)) {
        plr.teleport(Zone.PISCATORIS_FISHING_COLONY.anchor, TeleportStyle.REGULAR)
    }
}

/**
 * A command that changes the password of a player.
 */
cmd("changepass") {
    PasswordChange.start(plr)
}

/**
 * The most characters on one line of the `::commands` list.
 */
val COMMANDS_LINE_LENGTH = 45

/**
 * A command that automatically generates a list of commands.
 */
cmd("commands") {

    // Load commands from matcher.
    val commandMap = HashMultimap.create<PlayerRights, String>()
    for (key in Matcher.get<CommandEvent, CommandKey>().keys()) {
        commandMap.put(key.rights, key.name)
    }

    // Display them on the quest journal.
    val questJournal = QuestJournalInterface("@dbl@Luna ~ Commands")
    for (rights in PlayerRights.values()) {
        if (rights > plr.rights) {
            break
        }
        questJournal.addLine("@dbl@${rights.formattedName} commands")

        // Several commands per line, so every rank's list fits the journal's 100 lines.
        val line = StringBuilder()
        for (name in commandMap[rights].sorted()) {
            if (line.isNotEmpty() && line.length + name.length + 4 > COMMANDS_LINE_LENGTH) {
                questJournal.addLine(line.toString())
                line.clear()
            }
            line.append(if (line.isEmpty()) "::$name" else ", ::$name")
        }
        if (line.isNotEmpty()) {
            questJournal.addLine(line.toString())
        }
    }

    // And finally, open the quest journal!
    plr.overlays.open(questJournal)
}

/**
 * A command that tells how many players are currently online.
 */
cmd("players") {
    plr.sendMessage("Real players online: ${world.players.count { it != null && !it.isRealBot() }}.")
    plr.sendMessage("Bots online: ${world.bots.onlineCount}.")
}
