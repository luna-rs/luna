package game.content.mortton

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.mortton.ShadesOfMortton as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

object1(Quest.SHELF) { Quest.searchShelf(plr) }
object5(Quest.TABLE) { Quest.searchTable(plr) }
item1(Quest.DIARY) { plr.overlays.open(HerbiFlaxDiary()) }

for (id in listOf(Quest.LOAR_SHADOW, Quest.LOAR_SHADE)) {
    DeathHookHandler.addNpcHook(id) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
        death {
            (source as? Player)?.let {
                Quest.killedShade(it)
                FlamtaerTemple.defeatedNearTemple(it)
            }
        }
    }
}

for (id in listOf(Quest.RAZMIRE_AFFLICTED, Quest.RAZMIRE, Quest.ULSQUIRE_AFFLICTED, Quest.ULSQUIRE)) {
    val razmire = id == Quest.RAZMIRE_AFFLICTED || id == Quest.RAZMIRE
    npc1(id) { MorttonDialogue.talk(plr, targetNpc, razmire) }
    for (serum in MorttonSerum.temporary + MorttonSerum.permanent) {
        useItem(serum).onNpc(id) { MorttonSerum.treat(plr, targetNpc, usedItemIndex, serum) }
    }
}
useItem(Quest.DIARY).onNpc(Quest.APOTHECARY) { MorttonDialogue.showDiary(plr, targetNpc) }

for (id in MorttonSerum.locals.keys) {
    for (serum in MorttonSerum.temporary) {
        useItem(serum).onNpc(id) { MorttonSerum.treatLocal(plr, targetNpc, usedItemIndex, serum) }
    }
}
