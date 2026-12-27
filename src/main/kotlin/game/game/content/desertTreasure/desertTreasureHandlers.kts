package game.content.desertTreasure

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import game.content.desertTreasure.DesertTreasure as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.login(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
on(PlayerTickEvent::class) { Guardians.tick(plr) }
on(LogoutEvent::class) { Guardians.leave(plr) }

npc1(1918) { Introduction.archaeologist(plr, targetNpc) }
npc1(619) { Introduction.expert(plr) }
npc1(1922) { Introduction.village(plr, targetNpc) }
for ((item, material) in Introduction.materials) {
    useItem(item).onNpc(1922) { material.deliver(plr, item) }
    if (item != 565) useItem(item + 1).onNpc(1922) { material.deliver(plr, item + 1) }
}
val visions = listOf(
    "An icy trail twists beyond a troll child.",
    "A dark stranger sits at the Canifis inn.",
    "A well belches smoke near Pollnivneach.",
    "A merchant waits west of the Fishing Guild.",
    "Four empty sockets surround a pyramid.",
    "I see myself standing among the mirrors."
)
for ((index, text) in visions.withIndex()) {
    object1(6422 + index * 2) { if (plr.mirrors == 1) plr.newDialogue().text(text).open() }
}

npc1(1920) { Trials.malak(plr, targetNpc) }
npc1(1916) { Trials.smith(plr) }
npc1(216) { Trials.bless(plr) }
useItem(2355).onNpc(1916) { Trials.smith(plr) }
useItem(4658).onNpc(216) { Trials.bless(plr) }
useItem(4659).onNpc(1920) { Trials.malak(plr, targetNpc) }
useItem(233).onItem(1550) {
    if (plr.inventory.contains(233)) plr.inventory.replace(1550, 4668)
}
for ((pair, result) in Trials.recipes) {
    useItem(pair.first).onItem(pair.second) { Trials.mix(plr, pair.first, pair.second, result) }
}
useItem(4667).onObject(6437) { Trials.tomb(plr) }
useItem(1523).onObject(6448) { Trials.pick(plr) }
object1(6448) { Trials.pick(plr) }
for ((id, bit) in Trials.torches) {
    useItem(590).onObject(id) { Trials.light(plr, bit) }
}
object1(6420) { Trials.key(plr) }
for (gate in 6451..6452) {
    useItem(4656).onObject(gate) { Trials.gate(plr, gameObject) }
}

npc1(1082) { Trials.boots(plr) }
useItem(3105).onNpc(1082) { Trials.boots(plr) }
useItem(2351).onNpc(1082) { Trials.boots(plr) }
npc1(1932) { Trials.child(plr, targetNpc) }
useItem(1897).onNpc(1932) {
    if (Quest.hunting(plr) && plr.ice == 0 && plr.inventory.remove(1897)) {
        plr.ice = 1
        plr.sendMessage("The child stops crying. Ask what happened.")
    }
}
for (id in listOf(6455, 6461, 6462)) object1(id) { Trials.climb(plr, id) }
for ((id, bit) in mapOf(1943 to 1, 1945 to 2)) {
    npc1(id) { plr.sendMessage("A troll is trapped in the ice. Smash it to free them.") }
    npc2(id) { Trials.smash(plr, bit) }
}
for (id in listOf(1913, 1914, 1974, 1975, 1977) + (1936..1942)) {
    DeathHookHandler.addNpcHook(id) {
        death { (source as? Player)?.let { Guardians.killed(it, victim) } }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}

for (gem in Diamond.values()) {
    for (column in Diamond.values()) {
        useItem(gem.item).onObject(column.column) {
            if (gem == column) gem.insert(plr)
            else plr.sendMessage("This obelisk needs a different diamond.")
        }
    }
}
npc1(1970) {
    val spirit = targetNpc
    if (Quest.stage(plr) == Quest.PYRAMID && plr.diamonds == 15) {
        plr.newDialogue().npc(1971, "Where are the armies of Zaros? How long have I been bound here?")
            .npc(1971, "The empire has fallen, yet its magic survives. I will teach it to you.")
            .npc(1971, "Pray at this altar whenever you wish to change your spells.")
            .then {
                if (it.isAlive && it.position.isWithinDistance(spirit.position, 4)) Quest.finish(it)
            }.open()
    }
}

for (id in listOf(5043, 5044)) {
    object1(id) {
        if (plr.position.x >= 2839) plr.move(Position(2837, 3739))
        else if (plr.ice >= 2) plr.move(Position(2839, 3739))
        else plr.sendMessage("The troll child needs your help.")
    }
}
object1(6456) { plr.move(Position(2854, 3809, 1)) }
for (id in listOf(6553, 6555)) {
    object1(id) {
        if (Quest.stage(plr) >= Quest.PYRAMID) plr.move(Position(3233, if (plr.y > 9324) 9323 else 9325))
    }
}
