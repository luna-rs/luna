package game.content.familyCrest

import api.combat.death.DeathHookHandler
import api.combat.magic.CombatSpellHandler
import api.predef.*
import game.content.familyCrest.FamilyCrestQuest as Quest
import game.content.questRewards.FamilyCrest.Son
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
npc1(Quest.BOOT) { FitzharmonDialogue.boot(plr, targetNpc) }

for (potion in Quest.antipoisons) {
    useItem(potion).onNpc(Son.JOHNATHON.npc) { FitzharmonDialogue.cure(plr, targetNpc, usedItemId, usedItemIndex) }
}

for ((index, part) in Quest.parts.withIndex()) {
    for (other in Quest.parts.drop(index + 1)) useItem(part).onItem(other) { Quest.restore(plr) }
}

for ((index, spell) in Quest.blasts.withIndex()) {
    CombatSpellHandler.spell(spell) { Quest.recordBlast(this, index) }
}

DeathHookHandler.addNpcHook(Quest.CHRONOZON) {
    death { (source as? Player)?.let { Quest.dropFragment(it, victim) } }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
