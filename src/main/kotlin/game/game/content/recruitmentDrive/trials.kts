package game.content.recruitmentDrive

import api.combat.death.DeathHookHandler
import api.predef.*
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { RecruitmentDrive.refresh(plr) }
button(RecruitmentDrive.JOURNAL) { RecruitmentDrive.journal(plr) }

for (room in Trial.entries) {
    npc1(room.examiner) { TrialSession.current(plr)?.talk(targetNpc) }
}
val scenery = Trial.entries.flatMap { listOf(it.portal, it.door) } +
    (7275..7287) + (7290..7301) + (7327..7340) + (7342..7351)
for (id in scenery.distinct()) {
    object1(id) { TrialSession.current(plr)?.click(gameObject) }
    if (id == 7342) object2(id) { TrialSession.current(plr)?.click(gameObject) }
}

for ((pair, _) in Laboratory.recipes) {
    useItem(pair.first).onItem(pair.second) {
        val session = TrialSession.current(plr)
        if (session?.room == Trial.LAB && session.started && !session.passed)
            session.lab.mix(session, pair.first, pair.second)
    }
}
for ((target, ids) in Laboratory.applications) {
    for (id in ids) useItem(id).onObject(target) {
        val session = TrialSession.current(plr)
        if (session?.room == Trial.LAB && session.started && !session.passed)
            session.lab.apply(session, id, gameObject)
    }
}
item1(5588) { if (TrialSession.current(plr)?.room == Trial.LAB) plr.newDialogue().text(Laboratory.NOTES).open() }

DeathHookHandler.addNpcHook(2285) {
    val knight = victim
    if (knight is SirLeye) {
        preDeath { knight.animation(io.luna.game.model.mob.block.Animation(knight.combatDef().deathAnimation)) }
        death {
            val session = TrialSession.current(knight.challenger)
            if (session?.opponent === knight && source === knight.challenger) {
                if (knight.challenger.appearance.isFemale) session.pass()
                else session.fail("No man can defeat Sir Leye. Try visiting the Make-over Mage.")
            }
        }
    } else DeathHookHandler.defaultNpcHook?.invoke(this)
}
