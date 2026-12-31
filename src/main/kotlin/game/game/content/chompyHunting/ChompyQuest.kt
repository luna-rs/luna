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
import io.luna.game.model.mob.Skill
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
                plr.sendText("You have completed the 'Chompy Bird' Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, OGRE_BOW))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("1,470 Cooking XP", 12151)
                plr.sendText("735 Ranged XP", 12152)
                plr.sendText("262 Fletching XP", 12153)
                plr.sendText("An Ogre Bow", 12154)
                plr.sendText("Ability to make Ogre Arrows", 12155)
            }
        })
    }

    fun journal(plr: Player) {
        val stage = stage(plr)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to the ogre @dre@Rantz @dbl@who|@dbl@lives @dre@East @dbl@of the @dre@Ogre City@dbl@, @dre@North @dbl@of the @dre@Swamp Pool.|")
                append("@dbl@To complete this quest I need:|")
                if (plr.skill(Skill.FLETCHING).staticLevel >= 5) {
                    append("@str@Level 5 Fletching|")
                } else {
                    append("@dre@Level 5 Fletching|")
                }
                if (plr.skill(Skill.COOKING).staticLevel >= 30) {
                    append("@str@Level 30 Cooking|")
                } else {
                    append("@dre@Level 30 Cooking|")
                }
                if (plr.skill(Skill.RANGED).staticLevel >= 30) {
                    append("@str@Level 30 Ranging|")
                } else {
                    append("@dre@Level 30 Ranging|")
                }
                if (plr.skill(Skill.FLETCHING).staticLevel >= 5 && plr.skill(Skill.COOKING).staticLevel >= 30 && plr.skill(Skill.RANGED).staticLevel >= 30) {
                    append("@dbl@I have all the @dre@stats @dbl@needed to complete this quest.")
                }
                return@buildString
            }

            if (stage == COMPLETE) {
                append("@str@Once I had Rantz's bow, it was easy to hunt chompy birds|@str@using the nearby swamp toads. I cooked and seasoned a|@str@Chompy Bird for Rantz and his family.")
                append("|@str@In return for this I got some experience in :|@str@Fletching, cooking and ranged. Plus I kept an ogre bow.|")
                append("|@red@QUEST COMPLETE!")
                return@buildString
            }
            append("@str@I found an ogre named Rantz near a cave just East of|@str@the Ogre City. When I spoke to him he seemed obsessed|@str@with using things called 'stabbers' to hunt 'Chompy Birds'.|")
            if (stage == STARTED) {
                append("|@dbl@I agreed to get @dre@Rants @dbl@some @dre@'stabbers'")
            }

            if (stage >= ARROWS) {
                append("|@str@It turned out that 'stabbers' are a kind of specially made|@str@ogre arrow that are quite sturdily constructed. I brought|@str@Rantz some so that he could catch 'chompy'.|")
                if (stage == ARROWS) {
                    append("|@dbl@Rantz says I need to get some '@dre@fatsy toadies@dbl@' to make the|@dre@chompy @dbl@come.")
                }
            }

            if (stage >= CHILDREN) {
                append("|@str@Rantz told me 'fatsy toadies' grow fat on swamp gas...|")
                if (stage < SHOWN) {
                    append("|@dbl@I need to bring @dre@Rantz @dbl@a '@dre@fatsy toady@dbl@' to catch @dre@chompy@dbl@.")
                }
            }

            if (stage >= SHOWN) {
                append("|@str@I managed to trap some 'fatsy toadies' by using some gas|@str@filled ogre bellows. I took the 'fatsy toady' to Rantz.|")
                if (stage == SHOWN) {
                    append("|@dbl@I should @dre@drop a toad @dbl@in the spot @dre@Rantz @dbl@showed to me")
                }
            }

            if (stage >= BAITED) {
                append("|@str@I dropped a fatsy toady on the spot Rantz showed me.|")
                if (stage < MISSED) {
                    append("|@dbl@I should see how @dre@Rantz @dbl@catches a @dre@Chompy Bird.")
                }
            }

            if (stage > BOW) {
                append("|@str@Rantz doesn't seem to be a very good shot... maybe I|@str@should try to shoot a chompy for him?|")
            } else if (stage == MISSED || stage == BOW) {
                if (plr.inventory.contains(ChompyHunting.OGRE_BOW)) {
                    append("|@str@Rantz doesn't seem to be a very good shot... maybe I|@str@should try to shoot a chompy for him?|")
                    append("|@dre@Rantz @dbl@has lent me an @dre@Ogre bow @dbl@so I can kill a @dre@chompy|@dre@bird.")
                } else {
                    append("|@dre@Rantz @dbl@doesn't seem to be a very good shot... maybe I|@dbl@should try to shoot a @dre@chompy @dbl@for him?")
                }
            }

            if (stage >= KILLED) {
                append("|@str@Rantz taught me how to use bloated swamp toads to lure|@str@Chompy Birds and hunt them. I've killed a chompy bird!|")
            }

            if (stage == KILLED) {
                if (plr.inventory.contains(ChompyHunting.RAW_CHOMPY)) {
                    append("|@str@Rantz stands no chance of shooting a chompy bird - he'll|@str@starve to death if I don't help him.|")
                    append("|@dbl@I should take this @dre@raw chompy @dbl@to @dre@Rantz.")
                } else {
                    append("|@dre@Rantz @dbl@stands no chance of shooting a @dre@chompy bird @dbl@- he'll|@dbl@starve to death if I don't @dre@help him.")
                }
            }

            if (stage >= MEAL) {
                append("|@str@I showed Rantz the chompy. He seemed quite impressed.|")
                if (stage == MEAL) {
                    append("|@dbl@That cheeky ogre @dre@Rantz @dbl@has asked me to @dre@cook @dbl@the @dre@chompy|@dbl@for him and his kids, and they want it @dre@seasoning @dbl@as well!")
                }
            }

            if (stage >= COOKED) {
                append("|@str@That cheeky ogre Rantz has asked me to cook the chompy|@str@for him and his kids, and they want it seasoning as well!|")
                if (stage == COOKED) {
                    append("|@dbl@I've @dre@cooked @dbl@the @dre@chompy @dbl@for that cheeky @dre@ogre @dbl@and his @dre@kids@dbl@,|@dbl@I'd better take it to them before they @dre@starve@dbl@!")
                }
            }
        }
        val journal = QuestJournalInterface("Big Chompy Bird Hunting")
        journal.addText(text)
        plr.overlays.open(journal)
    }
}
