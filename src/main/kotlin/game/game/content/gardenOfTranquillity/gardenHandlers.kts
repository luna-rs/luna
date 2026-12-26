package game.content.gardenOfTranquillity

import api.predef.*
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

import game.content.gardenOfTranquillity.Garden as Q
import game.skill.farming.Farming
import io.luna.game.model.item.Item
import io.luna.game.model.mob.block.Animation

on(LoginEvent::class) {
    Statues.clear(plr)
    Q.refresh(plr)
    Q.update(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Q.refresh(plr) }
on(PlayerTickEvent::class).filter { Q.stage(plr) >= 40 }.then {
    Q.update(plr)
    Statues.tick(plr)
}
on(LogoutEvent::class) { Statues.clear(plr) }
button(Q.BUTTON) { Q.journal(plr) }
item1(Q.LIST) { Q.journal(plr) }
npc1(Q.QUEEN) { GardenStory.queen(plr) }
npc1(Q.WISE) { GardenStory.wise(plr) }
npc1(2588) { GardenStory.althric(plr) }
npc1(2580) { Gardening.bernald(plr) }
for (item in (6453..6464) + Q.LIST) {
    useItem(item).onNpc(Q.QUEEN) { Q.journal(plr) }
}

for (bed in Bed.entries) {
    object2(bed.obj) { plr.sendMessage(bed.hint(plr)) }
    val tools = if (bed.pot) listOf(6032, 6034) else listOf(Farming.RAKE)
    for (item in tools + bed.seed) useItem(item).onObject(bed.obj) { bed.use(plr, item) }
}

object1(9209) {
    if (Q.stage(plr) == Q.COMPLETE && Q.value(plr, 985) > 8 && Q.exchange(plr, emptyList(), Item(6469))) {
        Q.set(plr, 985, Q.value(plr, 985) - 1)
        Q.grow(plr, 985, 300)
    }
}
for ((rose, seed) in mapOf(9260 to 6454, 9261 to 6455, 9262 to 6453)) {
    object1(rose) {
        val bed = Bed.entries.single { it.seed == seed }
        when {
            Q.stage(plr) != 40 || Q.value(plr, 977) < 2 -> plr.sendMessage("Ask Brother Althric before taking any seeds.")
            bed.state(plr) < 4 && !Q.owns(plr, seed) && Q.give(plr, seed) -> plr.sendMessage("You collect a rose seed.")
            else -> plr.sendMessage("You have enough seeds of this colour.")
        }
    }
}
useItem(Q.RING).onObject(884) {
    if (Q.value(plr, 977) == 1 && Q.value(plr, 966) == 0 && gameObject.position.x == 3084 &&
        gameObject.position.y == 3502 && Q.exchange(plr, listOf(Item(Q.RING)))) {
        Q.set(plr, 966, 1)
        plr.sendMessage("You drop the ring into Edgeville's well. You hear a faint splash.")
    }
}
for (rod in listOf(307, 309)) useItem(rod).onObject(884) {
    if (Q.value(plr, 966) == 1 && gameObject.position.x == 3084 && gameObject.position.y == 3502 &&
        rod in plr.inventory && Q.give(plr, Q.RING)) {
        Q.set(plr, 966, 0)
        plr.animation(Animation(2575))
        plr.sendMessage("Your hook catches the ring of charos.")
    }
}

for (cure in listOf(6036, 6468)) useItem(cure).onObject(9254) { Gardening.cure(plr, cure) }
for (tool in listOf(2347, 1755)) useItem(tool).onItem(1436) {
    if (tool in plr.inventory) Q.exchange(plr, listOf(Item(1436)), Item(6466))
}
useItem(233).onItem(6466) {
    if (233 in plr.inventory) Q.exchange(plr, listOf(Item(6466)), Item(6467))
}
useItem(6467).onItem(6036) {
    if (Q.value(plr, 978) == 1) Q.exchange(plr, listOf(Item(6467), Item(6036)), Item(6468))
    else plr.sendMessage("Ask Alain before experimenting with plant cure.")
}
for (tool in listOf(5329, 7409)) useItem(tool).onObject(9263) { Gardening.cut(plr) }
for (pot in Farming.FILLED_PLANT_POTS) useItem(6461).onItem(pot) {
    if (Q.stage(plr) == 40 && Q.value(plr, 976) == 2 && Gardening.TROWEL in plr.inventory) {
        Q.exchange(plr, listOf(Item(6461), Item(pot)), Item(6462))
    } else plr.sendMessage("You need a gardening trowel and permission from Dantaera.")
}
for (can in Farming.WATERING_CANS) useItem(can).onItem(6462) { Gardening.water(plr, can) }

for (statue in Statues.Route.entries) {
    useItem(Q.TROLLEY).onObject(statue.source) { Statues.load(plr, statue) }
    object2(statue.plinth) { Statues.inspect(plr, statue) }
    for (option in 1..4) {
        when (option) {
            1 -> npc1(statue.actor) { Statues.push(plr, targetNpc, 1) }
            2 -> npc2(statue.actor) { Statues.push(plr, targetNpc, 2) }
            3 -> npc3(statue.actor) { Statues.push(plr, targetNpc, 3) }
            4 -> npc4(statue.actor) { Statues.push(plr, targetNpc, 4) }
        }
    }
}
