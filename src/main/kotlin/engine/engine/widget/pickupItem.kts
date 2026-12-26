package engine.widget

import api.predef.*
import game.content.templeOfIkov.IkovDungeon
import game.content.clockTower.ClockTower
import game.content.legendsQuest.LegendsEncounters
import game.content.witchsHouse.WitchsHouse
import game.content.shiloVillage.Nazastarool
import game.content.dwarfCannon.DwarfCannon
import game.content.fremennikTrials.BardTrial
import game.content.fremennikTrials.ManniTrial
import game.content.mageArena.MageArena
import game.content.heroesQuest.HeroesProofs
import game.content.heroesQuest.HeroesQuest
import game.content.fenkenstrain.Fenkenstrain
import game.content.murderMystery.MurderEvidence
import game.content.natureSpirit.NatureSpirit
import game.content.restlessGhost.RestlessGhost
import game.content.treasureTrails.TreasureTrails
import game.npc.spawn.whiteWolfMountain.DwarvenRockCake
import game.player.Messages
import game.player.Sound
import game.obj.resource.ZamorakWine
import game.skill.runecrafting.essencePouch.EssencePouch
import io.luna.game.event.EventPriority
import io.luna.game.event.impl.GroundItemClickEvent.PickupItemEvent
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.util.logging.LoggingSettings.FileOutputType
import org.apache.logging.log4j.util.Unbox.box

/**
 * An asynchronous logger that will handle item pickup logs.
 */
val logger = FileOutputType.ITEM_PICKUP.logger

/**
 * The `ITEM_PICKUP` logging level.
 */
val itemPickup = FileOutputType.ITEM_PICKUP.level

/**
 * The Werewolf Agility Course's stick, of which a player can only hold one.
 */
val WEREWOLF_STICK = 4179

/**
 * Pickup the item.
 */
on(PickupItemEvent::class, EventPriority.HIGH, InteractionPolicy.GROUND_ITEM_PICKUP_BIF) {
    if (plr.isEventBot) return@on
    val pickupItem = groundItem.toItem()
    val pouch = EssencePouch.ID_TO_POUCH[pickupItem.id]
    when {
        pickupItem.id == WitchsHouse.BALL && groundItem.position == WitchsHouse.ball && groundItem.isGlobal ->
            WitchsHouse.takeBall(plr)
        pickupItem.id in MageArena.capes && !MageArena.canTakeCape(plr) -> {
            plr.sendMessage("You may only possess one sacred cape at a time.")
            plr.sendMessage("The conflicting powers of the capes drive them apart.")
        }
        pickupItem.id == WEREWOLF_STICK && plr.inventory.contains(WEREWOLF_STICK) ->
            plr.sendMessage("That's somebody else's stick!")
        pickupItem.id == DwarfCannon.REMAINS && !DwarfCannon.canTakeRemains(plr) ->
            plr.sendMessage("You don't need to pick up those remains.")
        pickupItem.id == ManniTrial.KEG && !ManniTrial.canTakeKeg(plr) ->
            plr.sendMessage("The keg is reserved for Manni's drinking contest.")
        pickupItem.id == BardTrial.ROCK && !BardTrial.canTakeRock(plr) ->
            plr.sendMessage("Askeladden's pet rock is for Olaf's trial.")
        !TreasureTrails.canAcquire(plr, pickupItem.id) -> Unit
        pickupItem.id == HeroesQuest.FIRE_FEATHER && !HeroesProofs.canTakeFeather(plr) -> Unit
        ZamorakWine.onPickup(plr, groundItem) -> Unit
        pickupItem.id == Fenkenstrain.BRAIN && groundItem.position == Fenkenstrain.brainJar ->
            plr.sendMessage("Roavar stops you reaching over the bar. Try asking him about the jar.")
        MurderEvidence.takeFromScene(plr, groundItem) -> Unit
        RestlessGhost.isTowerSkull(groundItem) && !RestlessGhost.canTakeSkull(plr) -> Unit
        Nazastarool.pickup(plr, groundItem) -> Unit
        LegendsEncounters.touchHat(plr, groundItem) -> Unit
        IkovDungeon.guardStaff(plr, groundItem) -> Unit
        pickupItem.id == DwarvenRockCake.HOT -> DwarvenRockCake.pickUp(plr, groundItem)
        pickupItem.id in ClockTower.cogItems && !ClockTower.canTakeCog(plr, pickupItem.id) -> Unit

        !plr.inventory.hasSpaceFor(pickupItem) -> plr.sendMessage(Messages.inventoryFull())

        pouch != null && pouch.isOwnedBy(plr) ->
            plr.sendMessage("You can only have one ${pouch.displayName} essence pouch at a time.")

        world.items.pickUp(groundItem, plr) -> {
            plr.playSound(Sound.PICKUP_ITEM)
            plr.inventory.add(pickupItem)
            if (RestlessGhost.isTowerSkull(groundItem)) RestlessGhost.tookSkull(plr)
            if (pickupItem.id == NatureSpirit.BOWL) NatureSpirit.liftedBowl(plr, groundItem)
            TreasureTrails.acquired(plr, groundItem)
            logger.log(itemPickup, "{}: {}(x{})", plr.username, groundItem.def().name, box(groundItem.amount))
        }

        else -> plr.sendMessage("You were too late!")
    }
}
