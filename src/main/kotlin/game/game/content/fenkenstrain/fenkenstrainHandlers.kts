package game.content.fenkenstrain

import api.combat.death.DeathHookHandler
import api.predef.*
import game.content.fenkenstrain.Fenkenstrain as Q
import game.content.fenkenstrain.CastleObjects as Castle
import game.content.fenkenstrain.CastleDialogue as Story
import game.content.priestInPeril.PriestInPeril
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrance
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) {
    if (Q.has(plr, Q.DIRECTIONS)) Q.clear(plr, Q.DIRECTIONS)
    Q.refresh(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Q.refresh(plr) }
button(Q.JOURNAL) { Q.journal(plr) }

object1(5164) { Story.sign(plr) }
for (id in listOf(Q.DOCTOR, Q.PRISONER)) {
    npc1(id) { Story.doctor(plr, id) }
    npc2(id) { Q.steal(plr, id) }
}
npc1(Q.GARDENER) { Story.gardener(plr) }
npc1(1666) {
    if ((targetNpc as? GardenerGuide)?.owner === plr) Story.gardener(plr)
}
npc1(Q.MONSTER) { Story.monster(plr) }
npc1(Q.LORD) {
    if (Q.stage(plr) == Q.COMPLETE) plr.newDialogue().npc(1674,
        "My castle is mine again. I'll see that those who died here are buried properly.").open()
}

object1(5166) { Castle.book(plr, gameObject.position) }
useItem(4187).onItem(4188) { Castle.combine(plr, 4187, 4188, Q.STAR) }
object2(5167) {
    plr.sendMessage(if (gameObject.position == Position(3578, 3527) && !Q.has(plr, Q.MEMORIAL))
        "There is a star-shaped hollow in the stone." else "The memorial conceals a stairway.")
}
DeathHookHandler.addNpcHook(Q.EXPERIMENT) {
    death { (source as? Player)?.let { Q.dropKey(victim, it) } }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
useItem(Q.CAVERN_KEY).onObject(5170) {
    if (Q.unlock(plr, 5170)) Entrances.use(plr, Entrance.FENKENSTRAIN_CAVE_GATE)
}
for (id in 5162..5163) {
    object1(id) {
        if (id == 5162) Entrances.replace(gameObject, 5163, 12)
        else if (Q.stage(plr) >= Q.PARTS && Q.has(plr, Q.CAVE_OPEN)) Q.collect(plr, Q.CAVERN_KEY)
    }
}
object2(5163) { Entrances.replace(gameObject, 5162) }

for (id in 5168..5169) {
    object1(id) { Castle.read(plr, gameObject.position) }
    object2(id) { Castle.dig(plr, gameObject.position) }
    useItem(Q.SPADE).onObject(id) { Castle.dig(plr, gameObject.position) }
}
useItem(Q.BRAIN).onItem(Q.EMPTY_HEAD) { Castle.combine(plr, Q.BRAIN, Q.EMPTY_HEAD, Q.HEAD) }
for (item in Q.parts + listOf(Q.NEEDLE, Q.THREAD)) {
    useItem(item).onNpc(Q.DOCTOR) {
        if (Q.stage(plr) in Q.PARTS..Q.STITCH) Q.deliver(plr)
    }
}

useItem(Q.SHED_KEY).onObject(5174) { QuestDoors.cross(plr, gameObject) }
useItem(Q.TOWER_KEY).onObject(5172) { QuestDoors.cross(plr, gameObject) }
object1(5156) { Castle.cupboard(plr, gameObject) }
object2(5157) { Castle.cupboard(plr, gameObject) }
object3(5157) { Entrances.replace(gameObject, 5156) }
object1(5158) { Castle.cane(plr) }
for (brush in Q.BRUSH..4192) {
    useItem(Q.CANE).onItem(brush) { Castle.combine(plr, Q.CANE, brush, brush + 1) }
    useItem(Q.WIRE).onItem(brush) { Castle.combine(plr, Q.CANE, brush, brush + 1) }
}
for (id in listOf(5165, 5178, 5179)) {
    for (brush in Q.BRUSH..4193) useItem(brush).onObject(id) { Castle.sweep(plr, gameObject.position) }
}
object1(5176) { Castle.repair(plr) }
useItem(Q.ROD).onObject(5176) { Castle.repair(plr) }
useItem(2347).onObject(5176) { Castle.repair(plr) }
