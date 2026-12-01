package game.content.junglePotion

import api.predef.*
import api.predef.ext.*
import game.content.shiloVillage.ShiloDialogue
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { JunglePotion.refresh(plr) }
button(JunglePotion.JOURNAL_BUTTON) { JunglePotion.journal(plr) }
npc1(JunglePotion.TRUFITUS) { if (!ShiloDialogue.trufitus(plr)) JunglePotionDialogue.talk(plr) }

for (find in JunglePotion.Find.entries) {
    object2(find.objectId) { JunglePotion.search(plr, gameObject, find) }
    useItem(find.herb.id).onNpc(JunglePotion.TRUFITUS) { JunglePotionDialogue.dirtyHerb(plr) }
    useItem(find.herb.identified).onNpc(JunglePotion.TRUFITUS) {
        JunglePotionDialogue.offerHerb(plr, find, usedItemIndex)
    }
}
