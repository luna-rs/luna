package game.content.plagueCity

import api.predef.*
import api.predef.ext.*
import game.content.plagueCity.PlagueCity as Quest
import game.content.plagueCity.PlagueCity.cellUnlocked
import game.content.plagueCity.PlagueCity.questPipeUsed
import game.content.plagueCity.PlagueCity.warrantShown
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrance
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.`object`.GameObject

on(LoginEvent::class) { Quest.refreshScene(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }

npc1(Quest.ALRENA) { PlagueCityDialogue.alrena(plr, targetNpc) }
npc1(Quest.JETHICK) { PlagueCityDialogue.jethick(plr, targetNpc) }
npc1(Quest.TED) { PlagueCityDialogue.rehnison(plr, targetNpc) }
npc1(Quest.MARTHA) { PlagueCityDialogue.rehnison(plr, targetNpc) }
npc1(Quest.BILLY) { plr.sendMessage("Billy isn't interested in talking.") }
npc1(Quest.MILLI) { PlagueCityDialogue.milli(plr, targetNpc) }
npc1(Quest.MOURNER) { PlagueCityDialogue.mourner(plr, targetNpc) }
npc1(Quest.CLERK) { PlagueCityDialogue.clerk(plr, targetNpc) }
npc1(Quest.BRAVEK) { PlagueCityDialogue.bravek(plr, targetNpc) }
npc1(Quest.ELENA_CELL) { PlagueCityDialogue.elena(plr, targetNpc) }
npc1(Quest.ELENA_HOME) { PlagueCityDialogue.elena(plr, targetNpc) }

useItem(Quest.CURE).onNpc(Quest.BRAVEK) { PlagueCityDialogue.bravek(plr, targetNpc, usedItemIndex) }

object1(Quest.CUPBOARD) {
    if (gameObject.position == Quest.cupboard) Entrances.replace(gameObject, Quest.CUPBOARD_OPEN)
}
object2(Quest.CUPBOARD_OPEN) {
    if (gameObject.position == Quest.cupboard) Entrances.replace(gameObject, Quest.CUPBOARD)
}
object1(Quest.CUPBOARD_OPEN) {
    if (gameObject.position != Quest.cupboard) return@object1
    if (Quest.stage(plr) >= Quest.MASK_MADE && Quest.give(plr, Quest.MASK)) {
        plr.sendMessage("You find a spare gas mask.")
    } else {
        plr.sendMessage("You find nothing in the cupboard.")
    }
}

object1(Quest.GRILL) {
    if (gameObject.position == Quest.grill && Quest.stage(plr) in Quest.DUG..Quest.TIED) {
        plr.sendVarbit(io.luna.game.model.mob.varp.Varbit(1786, 1))
        plr.sendMessage("The grill is too secure to pull off alone.")
    }
}
useItem(Quest.ROPE).onObject(Quest.GRILL) {
    if (gameObject.position == Quest.grill && Quest.stage(plr) == Quest.DUG &&
        plr.inventory.remove(usedItemIndex, Item(Quest.ROPE))) {
        Quest.advance(plr, Quest.DUG, Quest.TIED)
        Quest.refreshScene(plr)
        plr.sendMessage("You tie one end of the rope to the grill.")
    }
}
object1(Quest.PIPE) {
    if (gameObject.position != Quest.pipe) return@object1
    Entrances.use(plr, Entrance.PLAGUE_CITY_PIPE) {
        if (Quest.stage(it) == Quest.PIPE_OPEN && it.equipment[Equipment.HEAD]?.id == Quest.MASK) {
            it.questPipeUsed = true
        }
    }
}

object1(Quest.REHNISON_DOOR) {
    if (gameObject.position == Quest.rehnisonDoor) {
        QuestDoors.cross(plr, gameObject) {
            if (Quest.stage(plr) == Quest.PICTURE_SHOWN && plr.inventory.remove(Item(Quest.BOOK))) {
                Quest.advance(plr, Quest.PICTURE_SHOWN, Quest.BOOK_RETURNED)
                plr.sendMessage("Ted takes Jethick's book as you pass through the door.")
            }
        }
    } else QuestDoors.cross(plr, gameObject)
}

fun crossPlagueHouse(player: Player, door: GameObject) {
    QuestDoors.cross(player, door) {
        if (door.position !in Quest.plagueDoors) return@cross
        if (Quest.stage(player) == Quest.BRAVEK_CURED && player.inventory.contains(Quest.WARRANT)) {
            if (!player.warrantShown) player.sendMessage("You show Bravek's warrant to the mourner.")
            player.warrantShown = true
        } else if (Quest.stage(player) == Quest.MILLI_TOLD) {
            player.sendMessage("A black cross marks the door. Ask the mourner about Elena.")
        }
    }
}
for (id in Quest.plagueDoorIds) {
    object1(id) { crossPlagueHouse(plr, gameObject) }
    useItem(Quest.WARRANT).onObject(id) { crossPlagueHouse(plr, gameObject) }
}

object1(Quest.BARREL) {
    if (gameObject.position != Quest.barrel) return@object1
    if (Quest.stage(plr) == Quest.BRAVEK_CURED && plr.warrantShown && Quest.give(plr, Quest.KEY)) {
        plr.sendMessage("You find a small key in the barrel.")
    } else plr.sendMessage("You find nothing in the barrel.")
}

fun crossCell(player: Player, door: GameObject) {
    QuestDoors.cross(player, door) {
        if (door.position == Quest.cellDoor && Quest.stage(player) == Quest.BRAVEK_CURED && player.warrantShown &&
            player.inventory.contains(Quest.KEY)) {
            if (!player.cellUnlocked) player.sendMessage("You unlock Elena's cell with the small key.")
            player.cellUnlocked = true
        }
    }
}
object1(Quest.CELL_DOOR) { crossCell(plr, gameObject) }
useItem(Quest.KEY).onObject(Quest.CELL_DOOR) { crossCell(plr, gameObject) }

fun mix(ingredient: Int, base: Int, output: Int, message: String) {
    for ((used, target) in listOf(ingredient to base, base to ingredient)) {
        useItem(used).onItem(target) {
            if (plr.inventory[usedItemIndex]?.id == used && plr.inventory[targetItemIndex]?.id == target) {
                plr.inventory.remove(usedItemIndex, Item(used))
                plr.inventory.remove(targetItemIndex, Item(target))
                plr.inventory.add(Item(output))
                plr.sendMessage(message)
            }
        }
    }
}
mix(Quest.CHOCOLATE_DUST, Quest.MILK, Quest.CHOCOLATE_MILK, "You mix the chocolate into the milk.")
mix(Quest.SNAPE_GRASS, Quest.CHOCOLATE_MILK, Quest.CURE, "You stir the snape grass into the bucket.")

item1(Quest.NOTE) {
    plr.overlays.open(object : StandardInterface(1136) {
        override fun onOpen(plr: Player) {
            val recipe = listOf("Got a bncket of nnilk", "Tlen qrind sorne lcoculate",
                "vnith a pestal and rnortar", "ald the grourd dlocolate to tho milt", "fnales add 5cme snape gras5")
            for (line in 2..13) plr.sendText(recipe.getOrElse(line - 6) { "" }, 1137 + line)
        }
    })
}
item1(Quest.SCROLL) { Quest.readScroll(plr, index) }
