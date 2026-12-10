package engine.widget

import api.predef.*
import engine.item.developerItem.DeveloperItemHandler
import game.content.chompyHunting.ChompyHunting
import game.content.gertrudesCat.GertrudesCat
import game.content.mageArena.MageArena
import game.content.witchsHouse.WitchsGarden
import game.content.witchsHouse.WitchsHouse
import game.content.merlinsCrystal.MerlinsCrystal
import game.content.monkeyMadness.MmPalace
import game.content.petCats.PetCats
import game.content.treasureTrails.TreasureTrails
import game.item.degradable.DegradableDropWarningDialogue
import game.item.degradable.DegradableEquipmentHandler
import game.player.Sound
import game.skill.runecrafting.essencePouch.EssencePouch
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.DropItemEvent
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.dialogue.DestroyItemDialogue
import io.luna.util.logging.LoggingSettings.FileOutputType
import org.apache.logging.log4j.util.Unbox.box

/**
 * An asynchronous logger that will handle item drop logs.
 */
val logger = FileOutputType.ITEM_DROP.logger

/**
 * The logging level.
 */
val itemDrop = FileOutputType.ITEM_DROP.level

// Global engine-level event for dropping items.
on(DropItemEvent::class, EventPriority.HIGH) {
    val item = plr.inventory[index]
    val itemDef = item.itemDef
    if (item.id == DeveloperItemHandler.ITEM_ID) {
        if (DeveloperItemHandler.allowed(plr)) plr.sendMessage("You cannot drop Luna's toy.")
        return@on
    }
    if (plr.isEventBot) {
        plr.inventory[index] = null
        plr.overlays.closeWindows()
        return@on
    }
    if (item.id == WitchsHouse.CHEESE && plr.z == 0 && plr.x in 2901..2903 && plr.y in 3466..3467 &&
        WitchsGarden.lureMouse(plr, index)) return@on
    if (ChompyHunting.releaseToad(plr, index)) return@on
    if (PetCats.release(plr, index)) return@on
    if (GertrudesCat.releaseKitten(plr, index)) return@on
    if (MmPalace.release(plr, index)) return@on
    if (item.id == MerlinsCrystal.BAT_BONES && MerlinsCrystal.dropBones(plr, index)) return@on
    val clueScroll = TreasureTrails.isScroll(item.id)
    if (MageArena.dropCape(plr, index)) {
        plr.overlays.closeWindows()
    } else if(DegradableEquipmentHandler.isDropRestricted(item.id)) {
        plr.overlays.open(DegradableDropWarningDialogue(index, item.id))
    } else if (clueScroll || (itemDef.isTradeable || EssencePouch.ID_TO_POUCH.containsKey(item.id)) &&
        !itemDef.inventoryActions.contains("Destroy")) {
        val drop = if (clueScroll) TreasureTrails.scrollDrop(plr, item)
        else GroundItem(ctx, item, plr.position, ChunkUpdatableView.localView(plr))
        if (world.items.register(drop)) {
            plr.inventory[index] = null
            if (clueScroll) TreasureTrails.releasedScroll(plr, item.id)
            plr.playSound(Sound.PUT_DOWN)
            plr.overlays.closeWindows()
        } else {
            plr.sendMessage("You cannot drop this here.")
        }
    } else {
        plr.overlays.open(DestroyItemDialogue(index, item.id))
    }
    logger.log(itemDrop, "{}: {}(x{})", plr.username, itemDef.name, box(item.amount))
}
