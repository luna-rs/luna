package game.player.command

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.drops.DropTableHandler
import api.predef.*
import engine.controllers.WildernessLocatableController.wildernessLevel
import engine.player.equipment.ItemsKeptOnDeath
import game.player.QuestJournalInterface
import game.skill.magic.Magic.teleport
import game.skill.magic.teleportSpells.TeleportStyle
import io.luna.Luna
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent
import io.luna.game.model.item.economy.ItemPriceData
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet

/**
 * Whether this player has hidden the yell channel with `::toggleyell`.
 */
private var Player.hidesYell by Attr.boolean().persist("hide_yell")

/**
 * When this player last teleported with `::home`, in epoch milliseconds.
 */
private var Player.lastHomeTeleport by Attr.long().persist("home_teleport_at")

/**
 * How long a player waits between `::home` teleports.
 */
val HOME_COOLDOWN = 5 * 60_000L

/**
 * When the server came online, in epoch milliseconds, or 0 while it is starting.
 */
var onlineSince = 0L

/**
 * The most rows `::drops` lists, leaving one journal line for the rest.
 */
val MAX_DROP_ROWS = 99

on(ServerLaunchEvent::class) { world.yellChat.setHidden { it.hidesYell } }

on(ServerReadyEvent::class) { onlineSince = System.currentTimeMillis() }

/**
 * Formats [amount] with thousands separators.
 */
fun grouped(amount: Long) = "%,d".format(amount)

/**
 * Teleports [plr] to the starting position, unless they used it in the last [HOME_COOLDOWN], are in the Wilderness or
 * in combat, or are teleblocked.
 */
fun home(plr: Player) {
    val wait = plr.lastHomeTeleport + HOME_COOLDOWN - System.currentTimeMillis()
    when {
        wait > 0 -> plr.sendMessage("You can teleport home again in ${CommandInput.duration(wait)}.")
        plr.wildernessLevel > 0 -> plr.sendMessage("You can't teleport home from the Wilderness.")
        plr.combat.inCombat() -> plr.sendMessage("You can't teleport home during combat.")
        plr.status.isTeleBlocked() -> plr.sendMessage("A magical force stops you from teleporting.")
        else -> plr.teleport(Luna.settings().game().startingPosition(), TeleportStyle.REGULAR,
                             onTeleport = { plr.lastHomeTeleport = System.currentTimeMillis() })
    }
}

/**
 * Shows your level and experience in a skill, or your total level: `::xp [skill]`.
 */
cmd("xp") {
    if (args.isEmpty()) {
        val total = plr.skills.sumOf { it.staticLevel }
        val experience = plr.skills.sumOf { it.experience.toLong() }
        plr.sendMessage("Total level $total, ${grouped(experience)} XP.")
        return@cmd
    }
    val id = SkillLevels.find(getInputFrom(0))
    if (id == null) {
        plr.sendMessage("There is no skill named '${getInputFrom(0)}'.")
        return@cmd
    }
    val skill = plr.skill(id)
    val level = skill.staticLevel
    val experience = skill.experience.toLong()
    val current = if (skill.level != level) " (currently ${skill.level})" else ""
    plr.sendMessage("${skill.name}: level $level$current, ${grouped(experience)} XP.")
    if (level < SkillLevels.MAX_LEVEL) {
        val next = SkillSet.experienceForLevel(level + 1) - experience
        plr.sendMessage("${grouped(next)} XP to level ${level + 1}.")
    }
}

/**
 * Teleports you to the starting area every few minutes: `::home`.
 */
cmd("home") { home(plr) }

/**
 * The same as `::home`, for players who are stuck: `::stuck`.
 */
cmd("stuck") { home(plr) }

/**
 * Shows what an item trades for in the bot economy: `::price <item>`.
 */
cmd("price") {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::price <item>")
        return@cmd
    }
    val text = getInputFrom(0)
    val id = CommandInput.item(text)
    if (id == null) {
        plr.sendMessage(CommandInput.unknownItem(text))
        return@cmd
    }
    val base = itemDef(id).unnotedId.orElse(id)
    val def = itemDef(base)
    val value = "Store value ${grouped(def.value.toLong())} gp."
    when {
        base == 995 -> plr.sendMessage("Coins are worth 1 gp each.")
        !def.isTradeable -> plr.sendMessage("${def.name} can't be traded. $value")
        else -> {
            val data = world.economy.prices[base]
            val price = data?.price ?: ItemPriceData.computeInitialPrice(base).toDouble()
            val trades = data?.samples ?: 0L
            val source = if (trades > 0) "from ${grouped(trades)} trades" else "no trades seen yet"
            plr.sendMessage("${def.name}: about ${grouped(price.toLong())} gp ($source).")
            plr.sendMessage(value)
        }
    }
}

/**
 * Shows which items a death would keep and which it would lose: `::kept`. The equipment tab has a button for it too.
 */
cmd("kept") { plr.overlays.open(ItemsKeptOnDeath.journal(plr, Luna.settings().game().betaMode())) }

/**
 * Ranks everyone online by a skill, or by total level: `::top [skill]`.
 */
cmd("top") {
    val skillId = if (args.isEmpty()) null else SkillLevels.find(getInputFrom(0))
    if (args.isNotEmpty() && skillId == null) {
        plr.sendMessage("There is no skill named '${getInputFrom(0)}'.")
        return@cmd
    }
    fun level(next: Player) = if (skillId == null) next.skills.sumOf { it.staticLevel } else
        next.skill(skillId).staticLevel
    fun experience(next: Player) = if (skillId == null) next.skills.sumOf { it.experience.toLong() } else
        next.skill(skillId).experience.toLong()

    val ranked = world.players.sortedWith(compareByDescending<Player> { level(it) }.thenByDescending { experience(it) })
    val title = if (skillId == null) "Total level" else Skill.getName(skillId)
    val journal = QuestJournalInterface("Top players online: $title")
    for ((index, next) in ranked.take(10).withIndex()) {
        journal.addLine("${index + 1}. ${next.username}: level ${level(next)}, ${grouped(experience(next))} XP")
    }
    journal.newLine()
    journal.addLine("You are number ${ranked.indexOf(plr) + 1} of ${ranked.size} players online.")
    plr.overlays.open(journal)
}

/**
 * Lists what an NPC drops and how often: `::drops <npc>`.
 */
cmd("drops") {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::drops <npc>")
        return@cmd
    }
    val text = getInputFrom(0)
    val ids = CommandInput.npcs(text)
    val id = ids.firstOrNull { DropTableHandler.getDropTable(it) != null }
    if (id == null) {
        plr.sendMessage(if (ids.isEmpty()) "There is no NPC called '$text'." else
                            "${npcDef(ids.first()).name} has no drop table.")
        return@cmd
    }
    val npc = npcDef(id)
    val rates = DropRates.of(DropTableHandler.getDropTable(id)!!).sortedByDescending { it.chance }
    val journal = QuestJournalInterface("Drops: ${npc.name} (level ${npc.combatLevel})")
    for (rate in rates.take(MAX_DROP_ROWS)) {
        if (rate.table != null) {
            journal.addLine("${rate.table}: ${DropRates.format(rate.chance)}")
            continue
        }
        val item = itemDef(rate.id)
        val amount = when {
            rate.amount.first == rate.amount.last && rate.amount.first == 1 -> ""
            rate.amount.first == rate.amount.last -> " x${grouped(rate.amount.first.toLong())}"
            else -> " x${grouped(rate.amount.first.toLong())}-${grouped(rate.amount.last.toLong())}"
        }
        val noted = if (item.isNoted) " (noted)" else ""
        journal.addLine("${item.name}$amount$noted: ${DropRates.format(rate.chance)}")
    }
    if (rates.size > MAX_DROP_ROWS) {
        journal.addLine("...and ${rates.size - MAX_DROP_ROWS} more.")
    }
    plr.overlays.open(journal)
}

/**
 * Hides or shows yell messages from other players: `::toggleyell`.
 */
cmd("toggleyell") {
    plr.hidesYell = !plr.hidesYell
    plr.sendMessage(if (plr.hidesYell) "Yell messages are now hidden. Type ::toggleyell to show them again." else
                        "Yell messages are shown again.")
}

/**
 * Shows how long the server has been online: `::uptime`.
 */
cmd("uptime") {
    if (onlineSince == 0L) {
        plr.sendMessage("The server is still starting.")
    } else {
        plr.sendMessage("The server has been online for ${CommandInput.duration(System.currentTimeMillis() - onlineSince)}.")
    }
}
