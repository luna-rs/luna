/*
 * Adapted from LostCityRS/Content, quest_chompybird at
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. See LICENSE.txt.
 */
package game.content.chompyHunting

import api.predef.*
import api.predef.ext.*
import game.content.chompyHunting.ChompyHunting.BLOATED_TOAD
import game.content.chompyHunting.ChompyHunting.OGRE_ARROW
import game.content.chompyHunting.ChompyHunting.RAW_CHOMPY
import game.content.chompyHunting.ChompyHunting.lines
import game.content.chompyHunting.ChompyQuest as Quest
import game.content.questRewards.QuestRewards
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Rantz's request and the children's help with his hunting supplies.
 *
 * @author lare96
 */
object ChompyDialogue {
    const val HELP = "I'll make you some arrows."
    const val TRY = "Let me have a go."
    const val STRONG = "I'm strong enough. Please let me try."
    const val ASK = "How do we attract a chompy?"
    private const val RANTZ = Quest.RANTZ

    fun talk(plr: Player, npc: Npc) {
        val stage = Quest.stage(plr)
        fun say(text: String) = plr.newDialogue().npc(RANTZ, *lines(text)).open()
        when (stage) {
            0 -> plr.newDialogue().npc(RANTZ, "Hey, creature! Make me some stabbers!", "I wanna hunt da chompy!")
                .options("What are stabbers?", {
                    say("Arrows for da stabby chucker! Use achey logs, feathers and wolf bones.")
                }, "What's a chompy?", {
                    say("A big flappy bird. Best dinner for me, Fycie and Bugs!")
                }, HELP, {
                    it.newDialogue().npc(RANTZ, "Good! Me want six. Cut achey logs, add", "feathers and tips from wolf bones.")
                        .onLastOpen { p -> if (Quest.near(p, npc)) Quest.advance(p, 0, Quest.STARTED) }.open()
                }, "Make your own arrows!", { say("Maybe Rantz practise on creature instead!") }).open()
            Quest.STARTED -> {
                when {
                    Quest.flags(plr) and Quest.MADE_ARROWS == 0 ->
                        say("Make da arrows yourself! Cut achey logs, add feathers and tips from wolf bones.")
                    plr.inventory.computeAmountForId(OGRE_ARROW) < 6 -> say("Me need six stabbers for practice!")
                    else -> plr.newDialogue().npc(RANTZ, "Good stabbers! Me take six.")
                        .onLastOpen {
                            if (Quest.near(it, npc) && Quest.stage(it) == Quest.STARTED &&
                                it.inventory.removeExactly(Item(OGRE_ARROW, 6))) Quest.advance(it, Quest.STARTED, Quest.ARROWS)
                        }.open()
                }
            }
            Quest.ARROWS, Quest.CHILDREN, Quest.CHEST -> when {
                plr.inventory.contains(BLOATED_TOAD) -> showToad(plr, npc)
                else -> plr.newDialogue().npc(RANTZ, "We need da fat toady for da chompy!")
                    .options(ASK, {
                        it.newDialogue().npc(RANTZ, "Chompies like fat toadies. My kids play", "with da bellows in da cave. Ask dem!")
                            .onLastOpen { p -> if (Quest.near(p, npc)) Quest.advance(p, Quest.ARROWS, Quest.CHILDREN) }.open()
                    }, "Where do I put the bait?", { say("In da clearing south of here.") },
                    "I'll get a toad.", { say("Hurry up, creature!") }).open()
            }
            Quest.SHOWN, Quest.BAITED, Quest.EATEN -> say("Put da toady in da clearing south of here. Get more if dey gone!")
            Quest.MISSED -> plr.newDialogue().npc(RANTZ, "Da stabbers fly worse dan a dead dog!")
                .options("Keep trying.", { say("Grrr! You lookin' like a chompy!") }, TRY, {
                    it.newDialogue().npc(RANTZ, "You too weedy for my bow!")
                        .options(STRONG, { p ->
                            p.newDialogue().npc(RANTZ, "All right, borrow dis one. Don't cry", "when it hurts!")
                                .onLastOpen { actor -> Quest.lendBow(actor, npc) }.open()
                        }, "You'll just have to go hungry.", { say("Maybe I eat you instead!") }).open()
                }).open()
            Quest.BOW, Quest.KILLED -> when {
                !plr.inventory.contains(RAW_CHOMPY) -> say("Shoot da chompy, pluck it and bring me da raw bird!")
                stage == Quest.BOW -> say("Dat one smells old. Shoot your own chompy!")
                else -> plr.newDialogue().npc(RANTZ, "Lucky shot! Cook it on da spit north of here.")
                    .onLastOpen {
                        if (Quest.near(it, npc) && Quest.stage(it) == Quest.KILLED && it.inventory.contains(RAW_CHOMPY)) {
                            ChompyMeal.order(it, RANTZ)
                            Quest.advance(it, Quest.KILLED, Quest.MEAL)
                        }
                    }.then { if (Quest.stage(it) == Quest.MEAL) request(it, RANTZ) }.open()
            }
            Quest.MEAL -> request(plr, RANTZ)
            Quest.COOKED -> if (plr.inventory.contains(Quest.SEASONED)) {
                plr.newDialogue().npc(RANTZ, "Mmm! Dat smells good, creature!", "Bugs an' Fycie, dinner's ready!")
                    .onLastOpen { Quest.finish(it, npc) }.open()
            } else say("Where's da seasoned chompy? Cook us another!")
        }
    }

    fun showToad(plr: Player, npc: Npc) {
        val stage = Quest.stage(plr)
        plr.newDialogue().npc(RANTZ, "Dat's a good fat toady! Put it in da", "clearing straight south of here.")
            .onLastOpen {
                if (Quest.near(it, npc) && it.inventory.contains(BLOATED_TOAD) && stage in Quest.ARROWS..Quest.CHEST)
                    Quest.advance(it, stage, Quest.SHOWN)
            }.open()
    }

    fun child(plr: Player, npc: Npc) {
        val id = npc.id
        val chat = plr.newDialogue()
        val feathers = id == Quest.FYCIE
        val price = if (feathers) 50 else 10
        val goods = if (feathers) listOf(Item(314, 25)) else listOf(Item(1755), Item(946))
        val flag = if (feathers) Quest.FEATHERS else Quest.TOOLS
        when (Quest.stage(plr)) {
            Quest.STARTED -> chat.npc(id, "Good luck making Dad's stabbers!")
            Quest.CHILDREN, Quest.CHEST -> chat.npc(id, "We fill da bellows at da swamp bubbles",
                "and blow up toadies. Dad locked dem in", "da chest over dere. Lift da rock!")
            Quest.MEAL -> chat.npc(id, "Me wants ${ChompyMeal.order(plr, id)} wiv mine!")
            Quest.COMPLETE -> chat.npc(id, "Dat chompy was delicious!")
            else -> chat.npc(id, "Dad's hunting chompies.")
        }
        val hasTools = !feathers && goods.all { plr.inventory.contains(it.id) }
        if (Quest.flags(plr) and flag == 0 && !hasTools) {
            val offer = if (feathers) "25 feathers" else "a chisel and knife"
            chat.npc(id, "I got $offer for $price coins.")
                .options("Yes, please.", {
                    when {
                        !Quest.near(it, npc) || Quest.flags(it) and flag != 0 -> Unit
                        !QuestRewards.canPay(it, price) -> it.sendMessage("You don't have enough coins.")
                        it.inventory.computeRemainingSize() < goods.count { item -> item.id != 314 || !it.inventory.contains(314) } -> it.sendMessage("You need more inventory space.")
                        it.inventory.removeExactly(Item(995, price)) -> {
                            goods.forEach { item -> it.inventory.add(item) }
                            Quest.mark(it, flag)
                        }
                    }
                }, "No thanks.", {})
        }
        chat.open()
    }

    private fun request(plr: Player, id: Int) {
        val food = ChompyMeal.order(plr, id)
        val chat = plr.newDialogue().npc(id, "Me wants $food wiv mine!")
        chat.npc(id, "Ask Bugs and Fycie what dey want too.")
        chat.open()
    }
}
