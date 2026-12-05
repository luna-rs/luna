package game.content.undergroundPass

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import game.content.undergroundPass.UndergroundPassQuest as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }

npc1(Quest.KOFTIK_OUTSIDE) { Quest.meetKoftik(plr, targetNpc) }
npc1(Quest.NILOOF) { PassDoll.speakToNiloof(plr, targetNpc) }
npc1(PassDoll.CAT_NPC) { PassDoll.takeCat(plr) }
npc1(PassDoll.WITCH) { plr.sendMessage("Kardia is busy searching for her cat.") }

for ((id, badge) in PassQuestScenes.paladinBadges) {
    DeathHookHandler.addNpcHook(id) {
        death { (source as? Player)?.let { Quest.dropStoryItem(it, victim, badge) } }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
    npc1(id) {
        val dialogue = plr.newDialogue()
        if (Quest.stage(plr) >= Quest.CAVERN_ENTERED) {
            dialogue.npc(id, "You again! I know whose side you're on.")
                .then { if (Quest.near(it, targetNpc)) targetNpc.combat.attack(it) }
        } else if (id == 988 && Quest.stage(plr) == Quest.UNICORN_CRUSHED && !Quest.has(plr, Quest.JERRO_MET)) {
            dialogue.npc(id, "Take some food, traveller. It's dangerous past the great door.")
                .then {
                    val supplies = listOf(Item(2327, 2), Item(2003), Item(123), Item(2309, 2), Item(141))
                    if (Quest.near(it, targetNpc) && !Quest.has(it, Quest.JERRO_MET) &&
                        it.inventory.hasSpaceForAll(supplies)) {
                        it.inventory.addAll(supplies)
                        Quest.mark(it, Quest.JERRO_MET)
                    }
                }
        } else dialogue.npc(id, "Be careful, traveller. Evil things are abroad down here.")
        dialogue.open()
    }
}

for (orb in PassObstacles.ORBS) {
    useItem(orb).onObject(PassQuestScenes.FURNACE) { PassQuestScenes.burnOrb(plr, usedItemIndex, orb) }
}
for (offering in PassQuestScenes.offerings.keys) {
    useItem(offering).onObject(PassScenery.WELL_OF_BLOOD) { PassQuestScenes.offer(plr, usedItemIndex, offering) }
}
useItem(UndergroundPass.RAILING).onNpc(PassScenery.BOULDER) {
    PassQuestScenes.crushUnicorn(plr, targetNpc, usedItemIndex)
}
object2(PassDoll.WITCH_DOOR) {
    val slot = plr.inventory.computeIndexForId(PassDoll.CAT)
    if (slot >= 0) PassDoll.distractWitch(plr, slot)
    else plr.sendMessage("You knock on the door. There is no reply.")
}
useItem(PassDoll.CAT).onObject(PassDoll.WITCH_DOOR) { PassDoll.distractWitch(plr, usedItemIndex) }
object1(PassDoll.WITCH_WINDOW) { plr.sendMessage("Kardia seems to be looking for something.") }
for (id in listOf(PassDoll.WITCH_CHEST, PassDoll.OPEN_WITCH_CHEST)) {
    object1(id) { PassDoll.openWitchChest(plr, gameObject) }
}
useItem(PassDoll.BUCKET).onObject(PassDoll.BREW_BARREL) { PassDoll.drawBrew(plr, usedItemIndex) }
for (id in listOf(PassScenery.TOMB_LEFT, PassScenery.TOMB_RIGHT)) {
    useItem(PassDoll.BREW).onObject(id) { PassDoll.prepareTomb(plr, usedItemIndex) }
    useItem(PassDoll.TINDERBOX).onObject(id) { PassDoll.lightTomb(plr, gameObject) }
}
for (id in PassDoll.components.keys) {
    useItem(id).onItem(Quest.DOLL) {
        val componentSlot = if (usedItemId == id) usedItemIndex else targetItemIndex
        val dollSlot = if (usedItemId == Quest.DOLL) usedItemIndex else targetItemIndex
        PassDoll.addComponent(plr, componentSlot, id, dollSlot)
    }
}
item1(Quest.DOLL) { PassDoll.inspect(plr) }
item1(Quest.HISTORY) { PassDoll.read(plr, true) }
item1(PassDoll.RANDAS_JOURNAL) { PassDoll.read(plr, false) }
useItem(Quest.DOLL).onObject(PassQuestScenes.ALTAR) { PassQuestScenes.defeatIban(plr, usedItemIndex, gameObject) }

for ((id, amulet) in PassDoll.demonAmulets) {
    DeathHookHandler.addNpcHook(id) {
        death {
            val player = source as? Player ?: return@death
            if (Quest.stage(player) in Quest.DOLL_FOUND..Quest.IBAN_CONFRONTED && !Quest.has(player, Quest.SHADOW)) {
                Quest.dropStoryItem(player, victim, amulet)
            }
        }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}

DeathHookHandler.addNpcHook(PassDoll.KALRAG) {
    death { (source as? Player)?.let(PassDoll::blood) }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
