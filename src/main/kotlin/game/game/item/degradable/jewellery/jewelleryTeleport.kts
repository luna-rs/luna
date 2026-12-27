package game.item.degradable.jewellery

import api.predef.*
import api.predef.ext.*
import engine.bot.economy.BotConsumableDemand
import game.item.degradable.jewellery.TeleportJewellery.JewelleryDestination
import game.skill.magic.Magic.findLandingTile
import game.skill.magic.Magic.teleport
import game.skill.magic.teleportSpells.TeleportStyle
import io.luna.game.event.impl.ItemClickEvent
import io.luna.game.model.item.Item
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Invoked when the player initially rubs the jewellery. Opens [openDialogue] once the jewellery's menu delay passes.
 */
fun rub(plr: Player, event: ItemClickEvent, index: Int, jewellery: TeleportJewellery) {
    val source = if (event.interfaceId == plr.equipment.primaryWidget) plr.equipment else plr.inventory
    val piece = source[event.index] ?: return
    if (piece.id != jewellery.items[index]) return
    plr.sendMessage(jewellery.rub)
    if (jewellery.menuDelay == 0) {
        openDialogue(plr, source, event.index, piece, index, jewellery)
        return
    }
    plr.lock()
    world.scheduleOnce(jewellery.menuDelay) {
        plr.unlock()
        openDialogue(plr, source, event.index, piece, index, jewellery)
    }
}

/**
 * Opens the destination menu once the jewellery is rubbed. Potentially forwards to [teleport].
 */
fun openDialogue(plr: Player, source: ItemContainer, slot: Int, piece: Item, index: Int, jewellery: TeleportJewellery) {
    if (source[slot] !== piece) return
    val options = ArrayList<DialogueOption>(jewellery.destinations.size + 1)
    for (dest in jewellery.destinations) {
        options += DialogueOption(dest.option) { teleport(plr, dest, source, slot, piece, index, jewellery) }
    }
    options += DialogueOption("Nowhere.") {
        plr.resetDialogues()
        jewellery.nowhere?.let { plr.sendMessage(it) }
    }

    plr.newDialogue()
        .options(options)
        .title(jewellery.title)
        .open()
}

/**
 * Teleports the player once a destination is picked. The charge is only used once the player lands.
 */
fun teleport(plr: Player, destination: JewelleryDestination, source: ItemContainer, slot: Int,
             piece: Item, index: Int, jewellery: TeleportJewellery) {
    if (source[slot] !== piece) return
    val chargesLeft = jewellery.charges(jewellery.items[index]) - 1
    val landing = findLandingTile(destination.centre, destination.radius)
    plr.teleport(landing, TeleportStyle.REGULAR, jewellery.maxWildernessLevel, onLand = landed@{
        if (source[slot] !== piece) return@landed
        val nextId = jewellery.items.getOrNull(index + 1) ?: jewellery.emptyId
        source[slot] = nextId?.let(::Item)
        if (nextId == null) BotConsumableDemand.depleted(plr, jewellery.items.first())
        jewellery.landMessage(chargesLeft)?.let { plr.sendMessage(it) }
    }) {
        jewellery.castMessage(chargesLeft)?.let { plr.sendMessage(it) }
    }
}

for (jewellery in TeleportJewellery.values()) {
    for (index in 0 until jewellery.items.size) {
        item4(jewellery.items[index]) { rub(plr, this, index, jewellery) }
    }
    val emptyId = jewellery.emptyId
    val empty = jewellery.empty
    if (emptyId != null && empty != null) {
        item4(emptyId) { plr.sendMessage(empty) }
    }
}
