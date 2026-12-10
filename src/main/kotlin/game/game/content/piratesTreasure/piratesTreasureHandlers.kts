package game.content.piratesTreasure

import api.predef.*
import api.predef.ext.*
import game.content.piratesTreasure.PiratesTreasure as Quest
import game.obj.entrances.Entrances
import game.player.Sound
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder


fun offerTreasure(player: Player) {
    player.newDialogue()
        .player(Quest.START_OPTION)
        .npc(Quest.FRANK, "Arr, I might know where to find treasure, for a price.")
        .player(Quest.PRICE_QUESTION)
        .npc(Quest.FRANK, "Bring me a bottle of rum made on Karamja Island.")
        .then { Quest.start(it) }
        .open()
}

fun DialogueQueueBuilder.handRum(): DialogueQueueBuilder =
    npc(Quest.FRANK, "A deal's a deal. I sailed with a pirate captain called One-Eyed Hector.")
        .npc(Quest.FRANK, "He kept his treasure in a chest in his old room at the Blue Moon Inn in Varrock.")
        .then {
            if (Quest.tradeRum(it)) {
                Entrances.itemBox(it, Quest.KEY, "Frank takes the rum and gives you Hector's key.")
            }
        }

npc1(Quest.FRANK) {
    when (Quest.stage(plr)) {
        Quest.NOT_STARTED -> plr.newDialogue().npc(Quest.FRANK, "Arr, matey!")
            .options(Quest.START_OPTION, ::offerTreasure, "Arr!", {
                it.newDialogue().npc(Quest.FRANK, "Arr!").open()
            }, "Do you have anything for trade?", {
                it.newDialogue().npc(Quest.FRANK, "Nothing for sale, matey.").open()
            }).open()
        Quest.FETCH_RUM -> {
            val dialogue = plr.newDialogue().npc(Quest.FRANK, "Have ye brought some rum for yer ol' mate Frank?")
            if (Quest.RUM in plr.inventory) dialogue.player(Quest.RUM_REPLY).handRum()
            else dialogue.player("I haven't got it yet.").npc(Quest.FRANK, "The customs officer won't let you carry it off the island.")
            dialogue.open()
        }
        Quest.RECEIVED_KEY -> {
            plr.newDialogue().npc(Quest.FRANK, "Hector's chest is upstairs at the Blue Moon Inn in Varrock.")
                .then {
                    if (Quest.stage(it) == Quest.RECEIVED_KEY && Quest.KEY !in it.inventory &&
                        Quest.KEY !in it.bank && Quest.MESSAGE !in it.inventory && Quest.MESSAGE !in it.bank &&
                        it.inventory.add(Item(Quest.KEY))) {
                        Entrances.itemBox(it, Quest.KEY, "Frank hands you another chest key.")
                    }
                }.open()
        }
        Quest.READ_NOTE -> plr.newDialogue().npc(Quest.FRANK, "See where the message leads you, matey.").open()
        else -> plr.newDialogue().npc(Quest.FRANK, "Enjoy the treasure, matey!").open()
    }
}

useItem(Quest.RUM).onNpc(Quest.FRANK) {
    if (Quest.stage(plr) == Quest.FETCH_RUM) {
        plr.newDialogue().player("Frank, I have some Karamja rum.").handRum().open()
    }
}

object1(Quest.CHEST) {
    plr.sendMessage("The chest is locked.")
}

useItem(Quest.KEY).onObject(Quest.CHEST) {
    if (Quest.stage(plr) != Quest.RECEIVED_KEY || Quest.MESSAGE in plr.inventory ||
        !plr.inventory.replace(Quest.KEY, Quest.MESSAGE)) return@onObject
    val chest = gameObject
    plr.sendMessage("You unlock the chest and take the message inside.")
    if (world.removeObject(chest)) {
        val opened = world.addObject(Quest.OPEN_CHEST, chest.position, chest.objectType, chest.direction)
        world.scheduleOnce(10) {
            world.removeObject(opened)
            world.addObject(Quest.CHEST, chest.position, chest.objectType, chest.direction)
        }
    }
}

object1(Quest.GROCERY_CRATE) {
    plr.sendMessage("There are a lot of bananas in the crate.")
    Quest.retrieveRum(plr)
    plr.newDialogue()
        .options("Yes.", {
            if (it.inventory.add(Item(Quest.BANANA))) {
                it.sendMessage("You take a banana.")
                it.playSound(Sound.PICKUP_ITEM)
            }
        }, "No.", {}).title("Do you want to take a banana?").open()
}

for (tree in Quest.FILLED_TREE until Quest.EMPTY_TREE) {
    object1(tree) {
        val original = gameObject
        if (plr.inventory.computeRemainingSize() == 0) {
            plr.sendMessage("You don't have room for a banana.")
        } else if (world.removeObject(original)) {
            world.addObject(tree + 1, original.position, original.objectType, original.direction)
            plr.inventory.add(Item(Quest.BANANA))
            plr.sendMessage("You pick a banana.")
            plr.playSound(Sound.PICK)
            if (tree == Quest.FILLED_TREE) world.scheduleOnce(500) {
                val depleted = world.locator.findObjects(original.position, 0) {
                    it.id in Quest.FILLED_TREE + 1..Quest.EMPTY_TREE
                }.firstOrNull()
                if (depleted != null && world.removeObject(depleted)) {
                    world.addObject(Quest.FILLED_TREE, original.position, original.objectType, original.direction)
                }
            }
        }
    }
}
object1(Quest.EMPTY_TREE) { plr.sendMessage("There are no bananas left on the tree.") }

item1(Quest.MESSAGE) { Quest.readMessage(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.QUEST_BUTTON) { Quest.journal(plr) }
on(LoginEvent::class) { Quest.refresh(plr) }
