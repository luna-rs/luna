package game.content.treeGnomeVillage

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.addItem
import api.predef.ext.playJingle
import api.predef.numF
import api.quest.QuestProgress
import game.content.questRewards.QuestRewards
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saved story progress for Tree Gnome Village, based on Lost City revision 377.
 *
 * @author lare96
 */
object TreeGnomeVillage {
    const val BOLREN = 469
    const val MONTAI = 470
    const val WARLORD = 477
    const val COMMANDER = 478
    const val ORB = 587
    const val ORBS = 588
    const val AMULET = 589
    const val LOGS = 1511
    const val BALLISTA = 2181
    const val OPEN_CHEST = 2182
    const val CLOSED_CHEST = 2183
    const val WALL = 2185
    const val JOURNAL = 7380
    const val STARTED = 1
    const val SPOKEN_MONTAI = 2
    const val GIVEN_LOGS = 3
    const val FIND_TRACKERS = 4
    const val FIRED = 5
    const val RECOVERED = 6
    const val RETURNED = 7
    const val DEFEATED = 8
    const val COMPLETE = 9
    const val HELP = "Can I help at all?"
    const val ACCEPT = "I would be glad to help."
    const val GATHER = "Ok, I'll gather some wood."
    const val TRACK = "I'll try my best."
    const val RETURN_ORBS = "I will find the warlord and bring back the orbs."
    const val QUEST = "Talk about the stolen orbs."
    const val REQUEST_AMULET = "Ask about a Gnome amulet."
    const val BALLISTA_OPENING = "To fire the ballista you must first set the coordinates."
    val king = Position(2542, 3169)
    val montai = Position(2523, 3211)
    val warlord = Position(2457, 3302)
    val ballista = Position(2508, 3210)
    val wall = Position(2509, 3253)
    val chest = Position(2506, 3259, 1)
    val trackers = linkedMapOf(481 to Position(2502, 3261), 482 to Position(2524, 3257), 483 to Position(2496, 3235))
    private val progress = QuestProgress(PersistentVarp.TREE_GNOME_VILLAGE, COMPLETE, 2)
    private var Player.trackerHints by Attr.int().persist("tree_gnome_tracker_hints")

    fun stage(player: Player) = progress.stage(player)

    fun knowsHint(player: Player, id: Int) = player.trackerHints and (1 shl (id - 481)) != 0

    internal fun recordHint(player: Player, id: Int) {
        if (stage(player) == FIND_TRACKERS) player.trackerHints = player.trackerHints or (1 shl (id - 481))
    }

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (!player.isAlive || stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun leaveMaze(player: Player) {
        player.moveKeepingWindows(Position(2504, 3191))
        player.newDialogue().npc(473, "We're out of the maze now. Good luck, friend.").open()
    }

    internal fun handLogs(player: Player) {
        if (stage(player) != SPOKEN_MONTAI || !player.isAlive) return
        if (player.inventory.remove(Item(LOGS, 6))) {
            advance(player, SPOKEN_MONTAI, GIVEN_LOGS)
            player.newDialogue().npc(MONTAI, "Excellent! We can strengthen our defences now.",
                "Speak to me again about our next attack.").open()
        }
    }

    internal fun recoverOrb(player: Player) {
        val stage = stage(player)
        if (!player.isAlive || stage !in FIRED..RECOVERED) {
            player.sendMessage("You search the chest, but find nothing.")
            return
        }
        if (QuestRewards.owns(player, ORB)) {
            if (advance(player, FIRED, RECOVERED)) player.sendMessage("You verify the stolen orb in the chest.")
            else player.sendMessage("You already have the orb of protection.")
            return
        }
        if (!QuestRewards.give(player, ORB)) return
        advance(player, FIRED, RECOVERED)
        player.sendMessage("Inside the chest you find the stolen orb of protection.")
    }

    internal fun returnOrb(player: Player) {
        if (stage(player) != RECOVERED || !player.isAlive || !player.inventory.remove(Item(ORB))) return
        if (advance(player, RECOVERED, RETURNED)) leaveMaze(player)
    }

    internal fun defeatedWarlord(player: Player) {
        if (!player.isAlive || stage(player) !in RETURNED..DEFEATED) return
        advance(player, RETURNED, DEFEATED)
        if (QuestRewards.owns(player, ORBS)) return
        if (player.inventory.hasSpaceFor(Item(ORBS))) player.inventory.add(Item(ORBS))
        else player.world.addItem(ORBS, position = player.position, plr = player)
        player.sendMessage("The warlord falls. You find the orbs of protection in his satchel.")
    }

    internal fun giveAmulet(player: Player) {
        if (QuestRewards.owns(player, AMULET)) {
            player.newDialogue().npc(BOLREN, "You already have one of our sacred amulets.").open()
        } else if (QuestRewards.give(player, AMULET)) {
            player.newDialogue().npc(BOLREN, "Take this amulet, made from the same sacred stone as the orbs.").open()
        }
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !player.inventory.contains(ORBS) || !progress.complete(player, DEFEATED)) return
        player.inventory.remove(Item(ORBS))
        if (!QuestRewards.owns(player, AMULET)) QuestRewards.give(player, AMULET)
        val attack = player.skill(Skill.ATTACK)
        val before = attack.experience
        attack.addExperience(11_450.0)
        val xp = attack.experience - before
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nTree Gnome Village Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 260, AMULET))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("${numF(xp)} Attack XP", 12151)
                plr.sendText("Spirit Tree Access", 12152)
                plr.sendText("A Gnome Amulet", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Bolren@dbl@ at the center")
                append("|@dbl@of the @dre@Tree Gnome maze@dbl@, West of @dre@Port Khazard")
                append("||@dbl@I need to be able to defeat a @dre@level 112 Warlord")
                return@buildString
            }
            append("@str@I spoke to King Bolren who told me that one of their orbs of")
            append("|@str@protection has been stolen by Khazard troops.")
            if (stage > STARTED) {
                append("||@str@I spoke to Montai. The orb was in the Khazard stronghold")
                append("|@str@North of the battlefield, but it was secure in there.")
            } else if (stage == STARTED) {
                append("||@dre@Commander Montai@dbl@, @dre@North@dbl@ of the maze, can help me get it")
            }

            if (stage > SPOKEN_MONTAI) {
                append("||@str@I brought Montai logs to help fortify their defences.")
            } else if (stage == SPOKEN_MONTAI) {
                append("||@dbl@I need to bring Montai @dre@logs@dbl@ to fortify their defences")
            }

            if (stage > GIVEN_LOGS) {
                append("|@str@Now their defences were secure, they were ready to use the")
                append("|@str@Gnome Ballista to break through the enemy defences.")
            } else if (stage == GIVEN_LOGS) {
                append("|@dbl@I should speak to @dre@Montai@dbl@ again and see what to do next")
            }

            if (stage > FIND_TRACKERS) {
                append("||@str@I found the three trackers and used their coordinates to fire")
                append("|@str@the ballista straight into the Khazard stronghold.")
            } else if (stage == FIND_TRACKERS) {
                append("||@dbl@I need to head into the @dre@Battlefield@dbl@ and find the @dre@three Gnome")
                append("|@dre@trackers@dbl@ who have the @dre@firing coordinates@dbl@ and then fire the")
                append("|@dre@ballista!")
            }

            if (stage > FIRED) {
                append("|@str@With the stronghold breached by ballista fire, I was able to")
                append("|@str@make my way inside and recover the orb of protection.")
            } else if (stage == FIRED) {
                append("|@dbl@With the @dre@Khazard stronghold@dbl@ exposed I should get inside")
                append("|@dbl@and retrieve the gnomes' @dre@orb of protection.")
            }

            if (stage > RECOVERED) {
                append("||@str@I returned the orb to King Bolren, but while I was busy getting")
                append("|@str@it the Khazard troops invaded the village and stole the")
                append("|@str@remaining two orbs before heading north.")
            } else if (stage == RECOVERED) {
                append("||@dbl@I should return the @dre@orb@dbl@ to @dre@King Bolren@dbl@ immediately")
            }

            if (stage > RETURNED) {
                append("||@str@After a fierce battle I defeated the warlord who'd stolen")
                append("|@str@the orbs, and reclaimed them for the gnome people.")
            } else if (stage == RETURNED) {
                append("||@dbl@I should retrieve the @dre@two remaining orbs@dbl@ from the @dre@warlord")
            }

            if (stage > DEFEATED) {
                append("||@str@I returned them to King Bolren, and was rewarded for all")
                append("|@str@of my help to the Gnome people in recovering the orbs.")
            } else if (stage == DEFEATED) {
                append("||@dbl@I should return them now to @dre@King Bolren@dbl@ where they @dbl@belong")
            }

            if (stage == COMPLETE) {
                append("||@str@I can now use the gnome's spirit tree to teleport around the")
                append("|@str@world to places that are linked to the spirit tree!")
                append("||@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Tree Gnome Village")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
