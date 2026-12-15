package game.player.command

import api.bot.isRealBot

import api.predef.*
import api.predef.ext.*
import com.google.common.primitives.Ints
import game.skill.farming.*
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.chunk.Chunk
import io.luna.game.model.item.Bank.DynamicBankInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerRights
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.NumberInput

/**
 * A command that makes all stats 99.
 */
cmd("master", RIGHTS_ADMIN) {
    plr.skills.forEach { it.experience = SkillSet.MAXIMUM_EXPERIENCE.toDouble() }
    plr.hitpoints.level = 99
    plr.sendMessage("You have set all your skills to level 99.")
}

/**
 * A command that clears the inventory, bank, or equipment of a player.
 */
cmd("empty", RIGHTS_ADMIN) {
    plr.newDialogue().options(
        "Empty inventory.", { it.inventory.clear() },
        "Empty bank.", { it.bank.empty() },
        "Empty equipment.", { it.equipment.clear() }).open()
}

// TODO@0.5.0 Combine these 3 commands into one
// TODO@0.5.0 Some sort of item (magic potato) with a bunch of these that can be used on a player (or entered by player name)
// view inv/bank/equip, view stats, move to location, bring to my location, kick/ban/mute etc. etc.
/**
 * A command that makes the player view someone's bank.
 */
cmd("viewbank", RIGHTS_ADMIN) {
    val viewing = usernameFrom(this)
    val viewingPlr = world.getPlayer(viewing).orElseThrow()
    val bankInterface = object : DynamicBankInterface("The bank of ${viewingPlr.username}") {
        override fun buildDisplayItems(player: Player?): ArrayList<Item> {
            val items = viewingPlr.bank.filterNotNull().toCollection(ArrayList())
            items.sortByDescending { itemDef(it.id).value * it.amount }
            return items
        }
    }
    plr.overlays.open(bankInterface)
    world.schedule(2) {
        if(DynamicBankInterface::class in plr.overlays) {
            bankInterface.onClose(plr)
            bankInterface.onOpen(plr)
        } else {
            it.cancel()
        }
    }
}

cmd("botitem", RIGHTS_ADMIN) {
    val item = getInputFrom(0).lowercase()
    for (bot in world.players) {
        if (bot.isRealBot()) {
            if (bot.bank.filterNotNull().find { it.itemDef.name.lowercase() == item } != null) {
                val bankInterface = object : DynamicBankInterface("The bank of ${bot.username}") {
                    override fun buildDisplayItems(player: Player?): ArrayList<Item> {
                        val items = bot.bank.filterNotNull().toCollection(ArrayList())
                        items.sortByDescending { itemDef(it.id).value * it.amount }
                        return items
                    }
                }
                plr.overlays.open(bankInterface)
                break
            }
        }
    }

}

/**
 * A command that makes the player view someone's bank.
 */
cmd("viewtracked", RIGHTS_ADMIN) {
    val viewing = usernameFrom(this)
    val viewingPlr = world.getPlayer(viewing).orElseThrow()
    val bankInterface = object : DynamicBankInterface("The bank of ${viewingPlr.username}") {
        override fun buildDisplayItems(player: Player?): ArrayList<Item> {
            return ArrayList(viewingPlr.asBot().itemTracker.entrySet().map { Item(it.element, it.count) }.toList())
        }
    }
    plr.sendMessage("Item tracked count: ${viewingPlr.asBot().itemTracker.entrySet().size}")
    plr.overlays.open(bankInterface)
    world.schedule(2) {
        if(DynamicBankInterface::class in plr.overlays) {
            bankInterface.onClose(plr)
            bankInterface.onOpen(plr)
        } else {
            it.cancel()
        }
    }
}

/**
 * A command that shows someone's inventory, without letting the viewer take anything.
 */
cmd("viewinv", RIGHTS_MOD) {
    if (args.isEmpty()) {
        plr.sendMessage("Usage: ::viewinv <player>")
        return@cmd
    }
    val viewingPlr = CommandInput.online(plr, getInputFrom(0)) ?: return@cmd
    val bankInterface = object : DynamicBankInterface("The inventory of ${viewingPlr.username}") {
        override fun buildDisplayItems(player: Player?): ArrayList<Item> =
            viewingPlr.inventory.filterNotNull().toCollection(ArrayList())
    }
    plr.overlays.open(bankInterface)
    world.schedule(2) {
        if(DynamicBankInterface::class in plr.overlays) {
            bankInterface.onClose(plr)
            bankInterface.onOpen(plr)
        } else {
            it.cancel()
        }
    }
}


/**
 * A command that makes the player view someone's equipment.
 */
cmd("viewequip", RIGHTS_ADMIN) {
    val viewing = usernameFrom(this)
    val viewingPlr = world.getPlayer(viewing).orElseThrow()
    val bankInterface = object : DynamicBankInterface("The equipment of ${viewingPlr.username}") {
        override fun buildDisplayItems(player: Player?): ArrayList<Item> =
            viewingPlr.equipment.filterNotNull().toCollection(ArrayList())
    }
    plr.overlays.open(bankInterface)
    world.schedule(2) {
        if(DynamicBankInterface::class in plr.overlays) {
            bankInterface.onClose(plr)
            bankInterface.onOpen(plr)
        } else {
            it.cancel()
        }
    }
}


/**
 * A command that moves the player to another player.
 */
cmd("moveto", RIGHTS_ADMIN) {
    val name = getInputFrom(0)
    val target = world.getPlayer(usernameFrom(this))
    if (target.isPresent) {
        plr.move(target.get().position)
    } else {
        plr.sendMessage("Player '$name' not found.")
    }
}

/**
 * A command that teleports the player to an object matching the entered name.
 */
cmd("teleobj", RIGHTS_ADMIN) {
    val name = getInputFrom(0)
    val id = Ints.tryParse(name)
    val it = world.objects.iterator()
    val list = ArrayList<Position>()
    while (it.hasNext()) {
        val obj = it.next()
        if ((id != null && obj.id == id) || obj.def().name.equals(name, true)) {
            list += obj.position
        }
    }
    if (list.isNotEmpty()) {
        plr.move(list.random())
    } else {
        plr.sendMessage("No object location found for [name:$name|id:$id].")
    }
}

/**
 * A command that adds experience.
 */
cmd("addxp", RIGHTS_ADMIN) {
    val index = asInt(0)
    val amount = asInt(1)
    plr.skill(index).addExperience(amount.toDouble())
    plr.sendMessage("You have added $amount experience to skill ${Skill.getName(index)}.")
}

/**
 * A command that teleports you to the specified region.
 */
cmd("region", RIGHTS_ADMIN) {
    val id = asInt(0)
    val pos = Region(id).absPosition
    plr.move(pos)
}

/**
 * A command that teleports you to the specified chunk.
 */
cmd("chunk", RIGHTS_ADMIN) {
    val x = asInt(0)
    val y = asInt(1)
    val pos = Chunk(x, y).absPosition
    plr.move(pos)
}

/**
 * A command that moves a player to a different position.
 */
cmd("move", RIGHTS_ADMIN) {
    val x = asInt(0)
    val y = asInt(1)
    val z = when {
        args.size == 3 -> asInt(2)
        else -> plr.position.z
    }
    plr.move(Position(x, y, z))
}

/**
 * A command that moves a player up.
 */
cmd("up", RIGHTS_ADMIN) {
    plr.move(plr.position.translate(0, 0, 1))
}

/**
 * A command that moves a player down.
 */
cmd("down", RIGHTS_ADMIN) {
    plr.move(plr.position.translate(0, 0, -1))
}

/**
 * A command that shuts the server down after <x> seconds.
 */
cmd("shutdown", RIGHTS_ADMIN) {
    plr.newDialogue().options(
        "Now", { gameService.scheduleSystemUpdate(8) },
        "1 Minute", { gameService.scheduleSystemUpdate(100) },
        "5 Minutes", { gameService.scheduleSystemUpdate(500) },
        "10 Minutes", { gameService.scheduleSystemUpdate(800) },
        "<x> Minutes", {
            plr.overlays.closeWindows()
            plr.overlays.open(object : NumberInput() {
                override fun input(player: Player, value: Int) {
                    gameService.scheduleSystemUpdate(value * 100)
                    plr.overlays.closeWindows()
                }
            })
        }).open()
}

/**
 * A command that changes your rights.
 */
cmd("set_rights", RIGHTS_DEV) {
    val rights = args[0]
    for (r in PlayerRights.values()) {
        if (r.name.equals(rights, true)) {
            plr.rights = r
            plr.sendMessage("Your player rights have been set to ${plr.rights}.")
            return@cmd
        }
    }
    plr.sendMessage("No rights found for [$rights]")
    plr.sendMessage("Input should be 'player' 'administrator' 'developer' etc.")
}

/**
 * A command that opens the player's bank.
 */
cmd("bank", RIGHTS_ADMIN) { plr.bank.open() }

/**
 * A command that turns the player into a non-player character.
 */
cmd("to_npc", RIGHTS_ADMIN) {
    val id = asInt(0)
    plr.transform(id)
}

/**
 * A command that spawns an item: `::item <id or name> [amount]`, such as `::item rune scimitar` or `::item 995 10k`.
 * Items that do not fit go to the bank, then the floor.
 */
cmd("item", RIGHTS_ADMIN) {
    val parts = args.filter { it.isNotBlank() }
    if (parts.isEmpty()) {
        plr.sendMessage("Usage: ::item <id or name> [amount]")
        return@cmd
    }
    val (itemText, amount) = CommandInput.itemAndAmount(parts)
    val id = CommandInput.item(itemText)
    if (id == null) {
        plr.sendMessage(CommandInput.unknownItem(itemText))
        return@cmd
    }
    plr.giveItem(Item(id, amount ?: 1))
}

/**
 * A command that moves a player to a different location by name.
 */
cmd("tele", RIGHTS_ADMIN) {
    var x = -1
    var y = -1
    var z = 0
    var target = getInputFrom(0).lowercase()
    var foundTarget : Boolean = false

    when(target) {
        "varrock" -> {
            x = 3210
            y = 3424
            foundTarget = true
        }
        "falador" -> {
            x = 2964
            y = 3378
            foundTarget = true
        }
        "edgeville" -> {
            x = 3093
            y = 3493
            foundTarget = true
        }
        "port_sarim" -> {
            x = 3023
            y = 3208
            foundTarget = true
        }
        "al_kharid" -> {
            x = 3293
            y = 3174
            foundTarget = true
        }
        "catherby" -> {
            x = 2813
            y = 3447
            foundTarget = true;
        }
        "seers_village" -> {
            x = 2708
            y = 3492
            foundTarget = true;
        }
        "canifis" -> {
            x = 3506
            y = 3496
            foundTarget = true;
        }
        "rimmington" -> {
            x = 2957
            y = 3214
            foundTarget = true;
        }
        "tzhaar" -> {
            x = 2480
            y = 5175
            foundTarget = true;
        }
        "lumbridge" -> {
            x = 3222
            y = 3218
            foundTarget = true;
        }
        "ardy_farm" -> {
            x = 2669
            y = 3375
            foundTarget = true;
        }
        "catherby_farm" -> {
            x = 2812
            y = 3463
            foundTarget = true;
        }
        "falador_farm" -> {
            x = 3058
            y = 3310
            foundTarget = true;
        }
        "ghost_farm" -> {
            x = 3605
            y = 3528
            foundTarget = true;
        }
        else -> {
            plr.sendMessage("Unkown location $target")
        }
    }
    if (foundTarget) {
        plr.move(Position(x, y, z))
    }
}
/**
 * A command that teleports the player to a farm with allotment patches (1-4).
 */
cmd("farmtele", RIGHTS_ADMIN) {
    val farms = listOf(
        Position(3052, 3302, 0), // Falador
        Position(2811, 3464, 0), // Catherby
        Position(2662, 3370, 0), // Ardougne
        Position(3600, 3523, 0)  // Port Phasmatys
    )
    val index = asInt(0)
    if (index in 1..farms.size) {
        plr.move(farms[index - 1])
    } else {
        plr.sendMessage("Usage: ::farmtele 1-${farms.size} (1=Falador, 2=Catherby, 3=Ardougne, 4=Phasmatys)")
    }
}
