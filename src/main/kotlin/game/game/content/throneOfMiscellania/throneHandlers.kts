package game.content.throneOfMiscellania

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.throneOfMiscellania.ThroneOfMiscellania as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.EmotePlayedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
on(EmotePlayedEvent::class) { MiscellaniaCourtship.emote(plr, animationId) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

npc1(Quest.VARGAS) { Quest.king(plr, targetNpc) }
npc1(Quest.GUARD) {
    plr.newDialogue().npc(Quest.GUARD, if (Quest.stage(plr) == Quest.COMPLETE) "Welcome back, Regent."
        else "King Vargas is receiving visitors in the throne room.").open()
}
npc1(Quest.SIGRID) { Quest.queen(plr, targetNpc) }
npc1(Quest.BRAND) { Quest.royal(plr, targetNpc) }
npc1(Quest.ASTRID) { Quest.royal(plr, targetNpc) }
npc1(Quest.GHRIM) { Quest.advisor(plr, targetNpc) }
npc1(Quest.DERRIK) { Quest.smith(plr, targetNpc) }
npc1(Quest.FLOWER_GIRL) { Quest.flowers(plr, targetNpc) }
object1(ManagingMiscellania.BOOKCASE) { ManagingMiscellania.giveBook(plr) }
item1(ManagingMiscellania.BOOK) { ManagingMiscellania.readBook(plr) }

button(ManagingMiscellania.DEPOSIT) { ManagingMiscellania.transfer(plr, deposit = true) }
button(ManagingMiscellania.WITHDRAW) { ManagingMiscellania.transfer(plr, deposit = false) }
button(ManagingMiscellania.HELP) { ManagingMiscellania.help(plr) }
for (widget in ManagingMiscellania.cookedButtons) button(widget) { ManagingMiscellania.cooked(plr) }
for (resource in ManagingMiscellania.Resource.entries) {
    button(resource.increase) { ManagingMiscellania.allocate(plr, resource, 1) }
    button(resource.decrease) { ManagingMiscellania.allocate(plr, resource, -1) }
}
for (subject in Quest.subjects) {
    DeathHookHandler.addNpcHook(subject) {
        death { (source as? Player)?.let(Quest::subjectKilled) }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}

useItem(Quest.PEN).onNpc(Quest.VARGAS) { Quest.king(plr, targetNpc) }
for (anthem in listOf(Quest.BAD_ANTHEM, Quest.GOOD_ANTHEM)) {
    useItem(anthem).onNpc(Quest.SIGRID) { Quest.queen(plr, targetNpc, anthem) }
}
for (log in Quest.penLogs) {
    useItem(Quest.NIB).onItem(log) {
        val usedNib = usedItemId == Quest.NIB
        val nibSlot = if (usedNib) usedItemIndex else targetItemIndex
        val logSlot = if (usedNib) targetItemIndex else usedItemIndex
        Quest.makePen(plr, nibSlot, logSlot, log)
    }
}
for (npcId in listOf(Quest.BRAND, Quest.ASTRID)) {
    val gifts = MiscellaniaCourtship.flowerItems + if (npcId == Quest.ASTRID) {
        MiscellaniaCourtship.bowItems + MiscellaniaCourtship.astridRings
    } else MiscellaniaCourtship.cakeItems + MiscellaniaCourtship.brandRings
    for (gift in gifts) {
        useItem(gift).onNpc(npcId) { MiscellaniaCourtship.offer(plr, targetNpc, usedItemIndex, gift) }
    }
}
