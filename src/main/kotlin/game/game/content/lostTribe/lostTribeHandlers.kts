package game.content.lostTribe

import api.predef.*
import game.content.lostTribe.LostTribe as Quest
import game.skill.mining.Pickaxe
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.EmotePlayedEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
on(EmotePlayedEvent::class).filter { animationId == 2127 }.then { TribeDialogue.bow(plr) }
on(PlayerTickEvent::class).filter { plr.y in 9600..9657 && plr.x in 3221..3325 && plr.z == 0 }
    .then { TribeCaves.trap(plr) }

npc1(Quest.SIGMUND) { TribeDialogue.sigmund(plr) }
npc2(Quest.SIGMUND) {
    when {
        Quest.stage(plr) != Quest.THEFT || Quest.flag(plr, Quest.CHEST) ->
            plr.sendMessage("Sigmund catches your hand and glares at you.")
        plr.skill(Skill.THIEVING).level < 13 -> plr.sendMessage("You need 13 Thieving to pick Sigmund's pocket.")
        else -> {
            plr.animation(Animation(881))
            Quest.recover(plr, Quest.KEY)
        }
    }
}
npc1(Quest.MISTAG) { TribeDialogue.mistag(plr) }
npc1(Quest.KAZGAR) { TribeDialogue.kazgar(plr) }

for (pick in Pickaxe.entries) {
    for (wall in listOf(6898, 6900, 6903, 6904)) {
        useItem(pick.id).onObject(wall) { TribeCaves.dig(plr, usedItemId, false) }
    }
    useItem(pick.id).onObject(6912) { TribeCaves.dig(plr, usedItemId, true) }
}
for (hole in listOf(6898, 6899, 6905, 6906)) object1(hole) { TribeCaves.squeeze(plr) }
for (marker in 6921..6924) object1(marker) {
    val direction = listOf("north", "south", "east", "west")[marker - 6921]
    plr.sendMessage("The goblin mark points $direction.")
}

object1(6916) {
    if (Quest.stage(plr) >= Quest.LIBRARY && Quest.consulted(plr)) Quest.recover(plr, Quest.BOOK)
    else plr.sendMessage("There are dozens of books on ancient history.")
}
item1(Quest.BROOCH) { plr.sendMessage("The brooch bears a curious angular goblin symbol.") }
item1(Quest.BOOK) {
    when {
        Quest.stage(plr) == Quest.LIBRARY && Quest.consulted(plr) && plr.inventory.contains(Quest.BROOCH) -> {
            plr.sendMessage("The badge matches the Dorgeshuun, the goblins of the strong spears!")
            Quest.advance(plr, Quest.LIBRARY)
        }
        else -> plr.sendMessage("The book shows the badges of the twelve goblin tribes.")
    }
}

object1(6910) {
    when {
        Quest.stage(plr) != Quest.THEFT || Quest.flag(plr, Quest.CHEST) -> plr.sendMessage("The chest is empty.")
        !plr.inventory.contains(Quest.KEY) -> plr.sendMessage("The lock is stamped with an S. I need a key.")
        plr.inventory.computeRemainingSize() < 2 -> plr.sendMessage("I need room for three pieces of clothing.")
        plr.inventory.remove(Quest.KEY) -> {
            for (id in listOf(4300, 4298, 4302)) check(plr.inventory.add(Item(id)))
            Quest.mark(plr, Quest.CHEST)
            plr.sendMessage("H.A.M. robes! Sigmund belongs to Humans Against Monsters!")
        }
    }
}
object1(6911) {
    if (Quest.stage(plr) == Quest.THEFT && Quest.flag(plr, Quest.CHEST)) Quest.recover(plr, Quest.SILVERWARE)
    else plr.sendMessage("You find nothing of interest.")
}
