package game.content.priestInPeril

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.natureSpirit.NatureSpiritDialogue
import game.content.priestInPeril.PriestInPeril as Quest
import game.obj.doors.Doors
import game.obj.doors.QuestDoors
import game.player.Sound
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

for (id in Quest.TEMPLE_DOORS) {
    object2(id) {
        if (Doors.isEntering(gameObject.position, gameObject.direction, plr.position)) {
            plr.playSound(Sound.KNOCK_KNOCK)
            PriestInPerilDialogue.knock(plr)
        } else Doors.toggle(world, plr, gameObject)
    }
}

object2(Quest.CELL) { PriestInPerilDialogue.cell(plr) }
npc1(Quest.TRAPPED_DREZEL) { PriestInPerilDialogue.cell(plr) }
npc1(Quest.DREZEL) {
    if (!NatureSpiritDialogue.drezel(plr, targetNpc)) PriestInPerilDialogue.mausoleum(plr)
}

useItem(Quest.GOLD_KEY).onObject(Quest.CELL) { plr.sendMessage("The golden key does not fit the lock.") }
useItem(Quest.IRON_KEY).onObject(Quest.CELL) {
    if (plr.inventory[usedItemIndex]?.id == Quest.IRON_KEY && Quest.advance(plr, Quest.FIND_KEY, Quest.UNLOCKED)) {
        plr.inventory[usedItemIndex] = null
        plr.sendMessage("You unlock Drezel's cell.")
        QuestDoors.cross(plr, gameObject)
    }
}

object1(Quest.WELL) {
    val water = if (Quest.stage(plr) >= Quest.COMPLETE) "clear" else "murky"
    plr.newDialogue().text("You look down the well and see the $water water of the River Salve.").open()
}
useItem(Quest.MURKY_WATER).onNpc(Quest.TRAPPED_DREZEL) { Quest.blessWater(plr, usedItemIndex) }
object1(Quest.COFFIN) {
    val message = if (Quest.stage(plr) >= Quest.COFFIN_SEALED) "The vampire is sealed inside. Best leave it alone."
                  else "You can hear something moving inside. Opening it would be unwise."
    plr.newDialogue().text(message).open()
}
useItem(Quest.BLESSED_WATER).onObject(Quest.COFFIN) { Quest.sealCoffin(plr, usedItemIndex) }
useItem(Quest.MURKY_WATER).onObject(Quest.COFFIN) { plr.sendMessage("Drezel should bless the water first.") }

for (id in SalveMonument.ids) {
    object1(id) { SalveMonument.study(plr, id) }
    object2(id) { SalveMonument.take(plr) }
    for (item in SalveMonument.offerings) {
        useItem(item).onObject(id) { SalveMonument.exchange(plr, id, usedItemIndex, usedItemId) }
    }
}

useItem(Quest.ESSENCE).onNpc(Quest.DREZEL) { Quest.handInEssence(plr) }
useItem(Quest.NOTED_ESSENCE).onNpc(Quest.DREZEL) {
    if (Quest.stage(plr) in Quest.ESSENCE_START until Quest.COMPLETE) {
        plr.sendMessage("Drezel needs the actual rune essence. He cannot use banknotes.")
    }
}

DeathHookHandler.addNpcHook(Quest.GUARDIAN) {
    death { (source as? Player)?.let(Quest::guardianKilled) }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}

DeathHookHandler.addNpcHook(Quest.KEY_MONK) {
    death { (source as? Player)?.let { Quest.dropKey(victim, it) } }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
