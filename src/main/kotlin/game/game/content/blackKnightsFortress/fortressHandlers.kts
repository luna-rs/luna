package game.content.blackKnightsFortress

import api.predef.*
import game.content.recruitmentDrive.RecruitmentDrive
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { BlackKnightsFortress.refresh(plr) }
button(BlackKnightsFortress.JOURNAL_BUTTON) { BlackKnightsFortress.journal(plr) }
npc1(BlackKnightsFortress.SIR_AMIK) {
    if (BlackKnightsFortress.stage(plr) == BlackKnightsFortress.COMPLETE) {
        RecruitmentDrive.amik(plr, targetNpc)
    } else {
        BlackKnightsFortress.speakToSirAmik(plr, targetNpc)
    }
}
npc1(BlackKnightsFortress.FORTRESS_GUARD) { BlackKnightsFortress.speakToGuard(plr) }
object1(BlackKnightsFortress.GRILL) { BlackKnightsFortress.listen(plr) }

for (cabbage in listOf(BlackKnightsFortress.CABBAGE, BlackKnightsFortress.DRAYNOR_CABBAGE)) {
    useItem(cabbage).onObject(BlackKnightsFortress.HOLE) { BlackKnightsFortress.sabotage(plr, cabbage) }
}
