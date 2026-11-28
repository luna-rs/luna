package game.content.fremennikTrials

import api.combat.death.DeathHookHandler
import api.combat.npc.NpcCombatHandler
import api.combat.npc.dsl.NpcCombatReceiver
import api.predef.*
import api.predef.ext.scheduleOnce
import game.skill.crafting.textileCrafting.TextileType
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { FremennikTrials.refresh(plr) }
button(FremennikTrials.JOURNAL_BUTTON) { FremennikTrials.journal(plr) }
npc1(FremennikTrials.BRUNDT) { FremennikTrials.talkToBrundt(plr) }

for (id in 4150..4157) object1(id) { SwensenMaze.takePortal(plr, id) }

npc1(SwensenMaze.SWENSEN) {
    val merchant = MerchantTrial.option(plr, targetNpc.id)
    if (!FremennikTrials.active(plr)) {
        plr.newDialogue().npc(targetNpc.id, "I am Swensen, the navigator for the Fremennik.").open()
    } else if (merchant == null) {
        SwensenMaze.offer(plr)
    } else {
        plr.newDialogue().npc(targetNpc.id, "What brings you to my house, outerlander?")
            .options(listOf(DialogueOption(SwensenMaze.CHALLENGE, SwensenMaze::offer), merchant)).open()
    }
}

npc1(MerchantTrial.Exchange.FISHERMAN.npc) {
    val dialogue = plr.newDialogue().npc(targetNpc.id, "I spend my days fishing these waters.")
    MerchantTrial.option(plr, targetNpc.id)?.let {
        dialogue.options(listOf(it, DialogueOption("Farewell.") { p -> p.overlays.closeWindows() }))
    }
    dialogue.open()
}

npc1(ManniTrial.MANNI) { ManniTrial.talk(plr, targetNpc) }
npc1(ManniTrial.SALESMAN) { ManniTrial.salesman(plr) }
npc1(ManniTrial.WORKMAN) {
    plr.newDialogue().npc(targetNpc.id, "Fixing this bridge was thirsty work.",
        "Get me a real beer and I'll make it worth your while.").open()
}
for (beer in ManniTrial.beer) {
    useItem(beer).onNpc(ManniTrial.WORKMAN) { ManniTrial.giveBeer(plr, beer, usedItemIndex) }
}
useItem(ManniTrial.STRANGE_OBJECT).onItem(ManniTrial.TINDERBOX) { ManniTrial.light(plr, usedItemIndex) }
useItem(ManniTrial.TINDERBOX).onItem(ManniTrial.STRANGE_OBJECT) { ManniTrial.light(plr, targetItemIndex) }
useItem(ManniTrial.LIT_OBJECT).onObject(ManniTrial.PIPE) { ManniTrial.place(plr) }
object1(ManniTrial.PIPE) { ManniTrial.place(plr) }
useItem(ManniTrial.KEG).onItem(ManniTrial.LOW_ALCOHOL_KEG) { ManniTrial.swap(plr) }
useItem(ManniTrial.LOW_ALCOHOL_KEG).onItem(ManniTrial.KEG) { ManniTrial.swap(plr) }

item1(DraugenHunt.EMPTY) { DraugenHunt.track(plr) }
item1(DraugenHunt.CHARGED) { plr.sendMessage("The Draugen's essence is already inside the talisman.") }
on(LogoutEvent::class) { DraugenHunt.logout(plr) }
NpcCombatHandler.typeMap[DraugenHunt.Draugen::class] = NpcCombatReceiver().apply {
    afterDamage { (this as DraugenHunt.Draugen).defeatedBy(it.attacker) }
}

npc1(WarriorTrial.THORVALD) { WarriorTrial.talk(plr) }
NpcCombatHandler.typeMap[WarriorTrial.Koschei::class] = NpcCombatReceiver().apply {
    afterDamage { (this as WarriorTrial.Koschei).trial.killed(this, it.attacker) }
    attack {
        val knight = npc as WarriorTrial.Koschei
        if (knight.id == WarriorTrial.LAST_FORM) melee { knight.trial.honour(knight, it) } else default()
    }
}
for (id in WarriorTrial.FIRST_FORM..WarriorTrial.LAST_FORM) {
    DeathHookHandler.addNpcHook(id) {
        // Recoil and other indirect hits can finish a form through the normal death lifecycle.
        death { (victim as? WarriorTrial.Koschei)?.let { it.trial.killed(it, source) } }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}

npc1(BardTrial.OLAF) { BardTrial.olaf(plr) }
npc1(BardTrial.LALLI) { BardTrial.lalli(plr) }
npc1(BardTrial.ASKELADDEN) { BardTrial.askeladden(plr) }
item1(BardTrial.ROCK) {
    plr.sendMessage("You offer your rock some food.")
    world.scheduleOnce(1) {
        if (plr.inventory.contains(BardTrial.ROCK)) plr.sendMessage("Your rock doesn't seem hungry.")
    }
}
item2(BardTrial.ROCK) {
    plr.animation(Animation(1333))
    plr.sendMessage("You stroke your pet rock.")
}
item3(BardTrial.ROCK) {
    plr.newDialogue().player("Who's a good rock? You are!").open()
}
item1(BardTrial.PERFORMANCE_LYRE) { BardTrial.play(plr, index) }
object1(BardTrial.TREE) { BardTrial.chop(plr) }
for (id in BardTrial.ingredients.keys) {
    useItem(id).onObject(BardTrial.CAULDRON) { BardTrial.addIngredient(plr, id, usedItemIndex) }
}
for (id in TextileType.SPINNING_WHEEL.objectIds) {
    useItem(BardTrial.FLEECE).onObject(id) { BardTrial.weave(plr, usedItemIndex) }
}
useItem(BardTrial.BRANCH).onItem(BardTrial.KNIFE) { BardTrial.carve(plr, usedItemIndex) }
useItem(BardTrial.KNIFE).onItem(BardTrial.BRANCH) { BardTrial.carve(plr, targetItemIndex) }
useItem(BardTrial.UNSTRUNG).onItem(BardTrial.STRING) { BardTrial.string(plr, usedItemIndex, targetItemIndex) }
useItem(BardTrial.STRING).onItem(BardTrial.UNSTRUNG) { BardTrial.string(plr, targetItemIndex, usedItemIndex) }
