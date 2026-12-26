package game.content.handInTheSand

import api.predef.*
import api.predef.ext.*
import game.content.handInTheSand.HandInTheSand as Quest
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.PlayerTickEvent
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { Quest.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
on(PlayerTickEvent::class).filter { Quest.stage(plr) in Quest.DISTRACT..Quest.QUESTION }.then { Quest.tick(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }

npc1(Quest.BERT) { SandDialogue.bert(plr) }
npc1(Quest.CAPTAIN) { SandDialogue.captain(plr) }
useItem(1917).onNpc(Quest.CAPTAIN) { SandDialogue.captain(plr) }
npc1(Quest.ZAVISTIC) { SandDialogue.wizard(plr) }
object1(Quest.BELL) { SandDialogue.wizard(plr) }
npc1(Quest.MAZION) { SandDialogue.mazion(plr) }
npc1(Quest.SANDY) { SandDialogue.sandy(plr) }
npc2(Quest.SANDY) { Quest.pocket(plr) }
object1(Quest.DESK) { Quest.desk(plr) }

item1(Quest.BERT_ROTA) { plr.newDialogue().text("Bert: sunrise to sunset, seven days a week.").open() }
item1(Quest.SANDY_ROTA) { plr.newDialogue().text("Bert: sunrise to noon. Afternoon shift: vacant.").open() }

useItem(1951).onItem(Quest.WATER) { Quest.mix(plr, Quest.WATER, 1951, Quest.JUICE) }
useItem(239).onItem(Quest.WATER) { plr.sendMessage("The redberries need to go in first.") }
useItem(239).onItem(Quest.JUICE) { Quest.mix(plr, Quest.JUICE, 239, Quest.DYE) }
useItem(Quest.DYE).onItem(4542) { Quest.mix(plr, Quest.DYE, 4542, Quest.LENS) }
useItem(Quest.LENS).onObject(Quest.COUNTER, InteractionPolicy.UNSPECIFIED_BIF) { Quest.focus(plr) }
useItem(Quest.SAMPLE).onItem(Quest.SERUM) { plr.sendMessage("Betty needs to add the sample herself.") }
useItem(Quest.SERUM).onObject(Quest.COFFEE) { Quest.dose(plr) }
item1(Quest.ORB) { Quest.activate(plr) }