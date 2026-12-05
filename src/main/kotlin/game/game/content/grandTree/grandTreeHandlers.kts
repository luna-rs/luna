package game.content.grandTree

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import engine.obj.LadderDestination
import game.content.grandTree.GrandTree as Quest
import game.content.grandTree.GrandTree.shipyardPassword
import game.content.monkeyMadness.MmNarnode
import game.content.monkeyMadness.MonkeyMadness
import game.obj.entrances.Entrances
import game.player.Sound
import game.skill.agility.Agility
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { GrandTreeScenes.restore(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_WIDGET) { Quest.journal(plr) }

npc1(Quest.KING) {
    if (GrandTreeScenes.owns(plr, targetNpc)) GrandTreeDialogue.king(plr, targetNpc)
}
npc1(Quest.GLOUGH) {
    if (GrandTreeScenes.owns(plr, targetNpc) && !MmNarnode.glough(plr)) GrandTreeDialogue.glough(plr, targetNpc)
}
npc1(Quest.CHARLIE, { _, _ -> Quest.prisonerReach }) {
    if (GrandTreeScenes.owns(plr, targetNpc)) GrandTreeDialogue.charlie(plr)
}
npc1(Quest.ANITA) { GrandTreeDialogue.anita(plr) }
npc1(Quest.SHIPYARD_WORKER) { GrandTreeDialogue.shipyardWorker(plr) }
npc1(Quest.FOREMAN) {
    if (MonkeyMadness.stage(plr) == MonkeyMadness.SHOWN_SEAL) MmNarnode.foreman(plr)
    else if (GrandTreeScenes.owns(plr, targetNpc)) GrandTreeDialogue.foreman(plr, targetNpc)
}
npc1(Quest.FEMI) { GrandTreeDialogue.femi(plr) }
useItem(Quest.BARK).onNpc(Quest.HAZELMERE_NPC) { GrandTreeDialogue.hazelmere(plr) }

for (id in listOf(Quest.BOOK, Quest.GLOUGHS_JOURNAL, Quest.MESSAGE, Quest.ORDER, Quest.PLANS)) {
    item1(id) { GrandTreeEvidence.read(plr, id) }
}

object1(Quest.CUPBOARD) {
    if (gameObject.position == Quest.cupboard && Entrances.replace(gameObject, Quest.OPEN_CUPBOARD) != null) {
        plr.playSound(Sound.DOOR_OPEN)
    }
}
object2(Quest.OPEN_CUPBOARD) {
    if (gameObject.position != Quest.cupboard) return@object2
    if (Quest.stage(plr) in Quest.PRISONER_SPOKEN..Quest.JOURNAL_FOUND && !Quest.owned(plr, Quest.GLOUGHS_JOURNAL)) {
        if (Quest.give(plr, Quest.GLOUGHS_JOURNAL)) {
            Quest.advance(plr, Quest.PRISONER_SPOKEN, Quest.JOURNAL_FOUND)
            plr.sendMessage("You've found Glough's journal!")
        } else plr.sendMessage("You need room for the journal.")
    } else plr.sendMessage("You find nothing in the cupboard.")
}
object3(Quest.OPEN_CUPBOARD) {
    if (gameObject.position == Quest.cupboard) Entrances.replace(gameObject, Quest.CUPBOARD)
}
object1(Quest.CHEST) {
    if (gameObject.position == Quest.chest) plr.sendMessage("The chest is locked.")
}
useItem(Quest.KEY).onObject(Quest.CHEST) {
    if (gameObject.position != Quest.chest || plr.inventory[usedItemIndex]?.id != Quest.KEY) return@onObject
    plr.animation(Animation(536))
    plr.playSound(Sound.CHEST_OPEN)
    Entrances.replace(gameObject, Quest.OPEN_CHEST, 5)
    if (Quest.stage(plr) in Quest.ANITA_CLUE..Quest.PLANS_FOUND && !Quest.owned(plr, Quest.PLANS)) {
        if (Quest.give(plr, Quest.PLANS)) {
            Quest.advance(plr, Quest.ANITA_CLUE, Quest.PLANS_FOUND)
            plr.sendMessage("You find Glough's invasion plans.")
        } else plr.sendMessage("You need room for the invasion plans.")
    } else plr.sendMessage("You search the chest and find nothing.")
}

object1(Quest.CLIMB_TREE) {
    if (gameObject.position == Quest.climbTree && Agility.checkLevel(plr, 25)) {
        Entrances.travel(plr, Quest.climbTree.translate(2, 1, 1), delay = 1, animation = 828)
    }
}
object1(Quest.CLIMB_DOWN_TREE) {
    if (gameObject.position == Quest.climbDownTree) {
        Entrances.travel(plr, Quest.climbDownTree.translate(-1, -1, -1), delay = 1, animation = 827)
    }
}
for (twig in Quest.twigs) {
    for (index in Quest.twigs.indices) {
        useItem(twig).onObject(Quest.PILLAR_T + index) {
            if (gameObject.position == Quest.pillarPosition(index)) Quest.placeTwig(plr, index, usedItemIndex)
        }
    }
}

for (id in Quest.rootIds) {
    object1(id) {
        if (gameObject.position in Quest.roots) {
            plr.animation(Animation(827))
            Quest.search(plr, gameObject.position)
        }
    }
}
object1(Quest.ROOT_DOOR) {
    val start = plr.position
    if (gameObject.position != Quest.rootDoor || start.y == Quest.rootDoor.y) return@object1
    val destination = start.translate(0, if (start.y < Quest.rootDoor.y) 2 else -2)
    if (!LadderDestination.canLand(destination)) return@object1
    plr.playSound(Sound.TANGLEVINE_APPEAR)
    gameObject.animate(452)
    Entrances.travel(plr, destination, delay = 2, animation = 810) { gameObject.animate(453) }
}

DeathHookHandler.addNpcHook(Quest.DEMON) {
    val npc = victim
    if (npc !is GrandTreeScenes.SceneNpc) {
        DeathHookHandler.defaultNpcHook?.invoke(this)
    } else {
        preDeath { npc.animation(Animation(npc.combatDef().deathAnimation)) }
        death {
            val owner = npc.owner
            if (source === owner && Quest.advance(owner, Quest.TRAPDOOR_SOLVED, Quest.DEMON_DEFEATED)) {
                npc.world.addItem(592, position = npc.position, plr = owner)
            }
            npc.world.npcs.remove(npc)
        }
    }
}

DeathHookHandler.addNpcHook(Quest.FOREMAN) {
    val npc = victim
    val player = source as? Player
    val dropPosition = npc.position
    if (npc is GrandTreeScenes.SceneNpc) {
        preDeath { npc.animation(Animation(npc.combatDef().deathAnimation)) }
        death {
            if (player === npc.owner) npc.world.addItem(526, position = npc.position, plr = player)
            npc.world.npcs.remove(npc)
        }
    } else DeathHookHandler.defaultNpcHook?.invoke(this)

    death {
        if (player != null && GrandTreeScenes.owns(player, npc) && player.shipyardPassword &&
            GrandTreeDialogue.canGetOrder(player)) {
            Quest.advance(player, Quest.RELEASED, Quest.ORDER_FOUND)
            npc.world.addItem(Quest.ORDER, position = dropPosition, plr = player)
            player.sendMessage("The foreman drops the lumber order.")
        }
    }
}
