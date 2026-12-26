/*
 * Adapted from LostCityRS/Content, quest_chompybird at
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. See LICENSE.txt.
 */
package game.content.chompyHunting

import api.predef.*
import api.predef.ext.*
import api.quest.QuestProgress
import game.content.chompyHunting.ChompyHunting.OGRE_BOW
import game.content.questRewards.QuestRewards
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.LocalProjectile
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Rantz's hunting lesson. The second varp holds the family's choices, separate from Luna's lifetime kill count.
 *
 * @author lare96
 */
object ChompyQuest {
    const val BUTTON = 673
    const val RANTZ = 1010
    const val FYCIE = 1011
    const val BUGS = 1012
    const val SEASONED = 2882

    const val STARTED = 5
    const val ARROWS = 10
    const val CHILDREN = 15
    const val CHEST = 20
    const val SHOWN = 25
    const val BAITED = 30
    const val EATEN = 35
    const val MISSED = 40
    const val BOW = 45
    const val KILLED = 50
    const val MEAL = 55
    const val COOKED = 60
    const val COMPLETE = 65

    const val MADE_ARROWS = 1
    const val FEATHERS = 64
    const val TOOLS = 128
    private val details = PersistentVarp.CHOMPY_HUNT_DETAILS
    private val progress = QuestProgress(PersistentVarp.BIG_CHOMPY_BIRD_HUNTING, COMPLETE, 2)

    fun stage(plr: Player) = progress.stage(plr)

    fun advance(plr: Player, from: Int, to: Int) {
        if (stage(plr) == from && progress.advance(plr, to)) refresh(plr)
    }

    fun refresh(plr: Player) {
        val colour = when (stage(plr)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        plr.queue(WidgetColourMessageWriter(BUTTON, colour))
    }

    fun flags(plr: Player) = plr.varpManager.getValue(details)

    fun mark(plr: Player, flag: Int) {
        plr.varpManager.setValue(details, flags(plr) or flag)
    }

    fun madeArrows(plr: Player) {
        if (stage(plr) == STARTED) mark(plr, MADE_ARROWS)
    }

    fun openedChest(plr: Player) = advance(plr, CHILDREN, CHEST)

    fun onHunt(plr: Player) = stage(plr) in SHOWN..KILLED

    fun birdAte(plr: Player, bird: ChompyBird) {
        if (stage(plr) !in BAITED..EATEN || !plr.position.isWithinDistance(bird.position, 24)) return
        advance(plr, BAITED, EATEN)
        bird.world.scheduleOnce(5) { tryShot(plr, bird) }
    }

    private fun tryShot(plr: Player, bird: ChompyBird) {
        if (stage(plr) != EATEN || bird.state != EntityState.ACTIVE || !bird.isAlive ||
            !bird.isBaitedBy(plr) || !plr.position.isWithinDistance(bird.position, 24)) return
        val rantz = plr.world.locator.findNpcs(bird.position, 24) { it.id == RANTZ }.firstOrNull() ?: return
        rantz.face(bird.position)
        rantz.speak("Dere's da chompy! I's gonna shoot it!")
        rantz.animation(Animation(1025))
        rantz.graphic(Graphic(243, 50))
        val impact = 46 + 5 * rantz.position.computeLongestDistance(bird.position)
        LocalProjectile.followEntity(rantz.context).setSourceEntity(rantz).setTargetEntity(bird)
            .setId(242).setTiming(41, impact).setStartHeight(38).setEndHeight(36)
            .setInitialSlope(15).setLaunchOffset(11).build().display()
        plr.world.scheduleOnce((impact + 29) / 30) {
            if (stage(plr) == EATEN && bird.state == EntityState.ACTIVE && bird.isAlive &&
                plr.position.isWithinDistance(bird.position, 24)) {
                rantz.speak("Grrr... de'ese arrows are rubbish!")
                plr.sendMessage("Rantz misses the chompy bird.")
                advance(plr, EATEN, MISSED)
            }
        }
    }

    fun near(plr: Player, npc: Npc) = plr.isAlive && npc.state == EntityState.ACTIVE &&
        plr.z == npc.z && plr.position.isWithinDistance(npc.position, 4)

    fun lendBow(plr: Player, npc: Npc) {
        if (!near(plr, npc) || stage(plr) != MISSED) return
        if (!QuestRewards.give(plr, OGRE_BOW)) return
        advance(plr, MISSED, BOW)
        plr.sendMessage("Rantz hands you an enormous ogre bow.")
    }

    fun finish(plr: Player, npc: Npc) {
        if (!near(plr, npc) || !plr.inventory.contains(SEASONED) || !progress.complete(plr, COOKED)) return
        plr.inventory.remove(Item(SEASONED))
        plr.cooking.experience += 1470.0
        plr.ranged.experience += 735.0
        plr.fletching.experience += 262.0
        refresh(plr)
        plr.playJingle(Jingles.QUEST_COMPLETE_1)
        plr.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nBig Chompy Bird Hunting!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, OGRE_BOW))
                val rewards = listOf("2 Quest Points", "1,470 Cooking XP", "735 Ranged XP", "262 Fletching XP",
                    "You keep the ogre bow")
                rewards.forEachIndexed { index, line -> plr.sendText(line, 12150 + index) }
            }
        })
    }

    fun journal(plr: Player) {
        val book = QuestJournalInterface("Big Chompy Bird Hunting")
        val stage = stage(plr)
        fun entry(at: Int, text: String) {
            val prefix = if (stage >= at) "@str@" else "@dbl@"
            ChompyHunting.lines(text, 46).forEach { book.addLine(prefix + it) }
            book.newLine()
        }
        if (stage == 0) {
            entry(STARTED, "I can start by talking to Rantz east of the ogre city, north of the swamp in the Feldip Hills.")
            for (skill in listOf(plr.fletching, plr.ranged, plr.cooking)) {
                val level = if (skill == plr.fletching) 5 else 30
                book.addLine((if (skill.staticLevel >= level) "@str@" else "@dre@") + "Level " + level + " " + skill.name)
            }
        } else if (stage == COMPLETE) {
            entry(COMPLETE, "I used swamp toads to hunt a chompy and cooked a meal for Rantz, Bugs and Fycie.")
            entry(COMPLETE, "I kept the ogre bow and earned Cooking, Ranged and Fletching experience.")
            book.addLine("@red@QUEST COMPLETE!")
        } else {
            entry(STARTED, "I offered to help Rantz hunt a chompy.")
            entry(ARROWS, "I need to finish making ogre arrows myself and bring six to Rantz. I need achey shafts, feathers and wolfbone arrowtips.")
            if (stage >= ARROWS) entry(CHILDREN, "I should ask Rantz how to attract chompies.")
            if (stage >= CHILDREN) entry(CHEST, "The children play with toads. The bellows are in the chest in their cave.")
            if (stage >= ARROWS) entry(SHOWN, "I must fill the bellows at the swamp bubbles, inflate a swamp toad and show Rantz.")
            if (stage >= SHOWN) entry(BAITED, "I should place a bloated toad in the clearing south of Rantz.")
            if (stage >= BAITED) entry(MISSED, "I should watch Rantz shoot when a bird eats the bait. I can replace lost bait.")
            if (stage >= MISSED) entry(BOW, "Rantz missed. I should ask to try his bow.")
            if (stage >= BOW) entry(KILLED, "I need to shoot a chompy with an ogre bow and ogre arrows.")
            if (stage >= KILLED) entry(MEAL, "I should pluck the bird and show Rantz the raw chompy.")
            if (stage >= MEAL) {
                entry(COOKED, "I should ask the family what they want and roast the bird on the spit north of Rantz.")
                ChompyMeal.orders(plr).forEach { book.addLine("@dbl@" + it) }
            }
            if (stage == COOKED) entry(COMPLETE, "I should give the seasoned chompy to Rantz.")
        }
        plr.overlays.open(book)
    }
}
