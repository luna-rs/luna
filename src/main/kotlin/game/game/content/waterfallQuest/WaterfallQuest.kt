/*
 * Adapted from LostCityRS/Content, quest_waterfall at
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. See LICENSE.txt.
 */
package game.content.waterfallQuest

import api.predef.attack
import api.predef.strength
import api.predef.ext.playJingle
import api.predef.ext.scheduleOnce
import api.quest.QuestProgress
import game.obj.doors.DoorPassageAction
import game.obj.doors.DoorType
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import game.obj.entrances.WaterfallApproach
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Waterfall's saved story, Golrie's handover, and the six pillars beneath Baxtorian Falls.
 *
 * @author lare96
 */
object WaterfallQuest {
    const val JOURNAL_BUTTON = 7350
    const val HADLEY = 302
    const val GERALD = 303
    const val ALMERA = 304
    const val HUDON = 305
    const val GOLRIE = 306
    const val BOOK = 292
    const val GOLRIE_KEY = 293
    const val PEBBLE = 294
    const val AMULET = WaterfallApproach.AMULET
    const val ASHES = 296
    const val EMPTY_URN = 297
    const val DUNGEON_KEY = 298
    const val BOOKCASE = 1989
    const val GOLRIE_CRATE = 1990
    const val GOLRIE_DOOR = 1991
    const val TOMBSTONE = 1992
    const val COFFIN = 1993
    const val CLOSED_CHEST = 1994
    const val OPEN_CHEST = 1995
    const val DUNGEON_CRATE = 1999
    const val DUNGEON_EXIT = 2000
    const val PUZZLE_DOOR = 2002
    const val PILLAR = 2004
    const val GLARIAL = 2006
    const val CHALICE = 2014
    const val ASH_CHALICE = 2015

    const val STARTED = 1
    const val SPOKE_TO_HUDON = 2
    const val READ_BOOK = 3
    const val ENTERED_TOMB = 4
    const val ENTERED_DUNGEON = 5
    const val ENTERED_PUZZLE = 6
    const val RAISED_ROOM = 8
    const val COMPLETE = 10
    const val ACCEPT = "How can I help?"

    private const val GOLRIE_FLAG = 1
    private const val ALL_RUNES = (1 shl 19) - 2
    private const val OPENED_GOLRIE_DOOR = 1 shl 19
    private const val DIAMOND = 1601
    private const val GOLD_BAR = 2357
    const val MITHRIL_SEEDS = 299
    private const val REWARD_XP = 13_750.0
    private val reward = listOf(Item(DIAMOND, 2), Item(GOLD_BAR, 2), Item(MITHRIL_SEEDS, 40))
    private val progress = QuestProgress(PersistentVarp.WATERFALL_QUEST, COMPLETE, 1)
    private val golrieDoorType = DoorType(GOLRIE_DOOR, 1543, null, null, null, 3)
    private val puzzleDoorType = DoorType(PUZZLE_DOOR, 2003, null, null, null, 3)

    val almera = Position(2522, 3498)
    val hudon = Position(2511, 3484)
    val bookcase = Position(2520, 3426, 1)
    val golrieCrate = Position(2548, 9565)
    val golrieDoor = Position(2515, 9575)
    val golrie = Position(2515, 9581)
    val tombstone = Position(2558, 3444)
    val tombEntry = Position(2554, 9844)
    val tombExit = Position(2556, 9844)
    val coffin = Position(2542, 9811)
    val chest = Position(2530, 9844)
    val dungeonCrate = Position(2589, 9888)
    val puzzleDoor = Position(2566, 9901)
    val raisedDoor = Position(2604, 9900)
    val statue = Position(2565, 9916)
    val raisedChalice = Position(2603, 9910)
    private val lowerChalice = Position(2565, 9911, 1)
    val pillars = listOf(Position(2562, 9910), Position(2562, 9912), Position(2562, 9914),
        Position(2569, 9910), Position(2569, 9912), Position(2569, 9914))
    val runes = listOf(556, 557, 555)

    fun stage(player: Player) = progress.stage(player)

    private fun advance(player: Player, from: Int, to: Int) {
        if (stage(player) == from && progress.advance(player, to)) refresh(player)
    }

    private fun flags(player: Player) = player.varpManager.getValue(PersistentVarp.WATERFALL_GOLRIE_AND_PUZZLE)

    private fun setFlag(player: Player, flag: Int) {
        player.varpManager.setAndSendValue(PersistentVarp.WATERFALL_GOLRIE_AND_PUZZLE, flags(player) or flag)
    }

    private fun runeFlag(pillar: Int, rune: Int) = 1 shl (1 + pillar * runes.size + rune)

    fun placed(player: Player, pillar: Int, rune: Int) = flags(player) and runeFlag(pillar, rune) != 0

    fun hasAmulet(player: Player) =
        player.inventory.contains(AMULET) || player.equipment[Equipment.AMULET]?.id == AMULET

    fun enteredTomb(player: Player, usedPebble: Boolean) {
        if (usedPebble) advance(player, READ_BOOK, ENTERED_TOMB)
    }

    fun enteredDungeon(player: Player) {
        if (hasAmulet(player)) advance(player, ENTERED_TOMB, ENTERED_DUNGEON)
    }

    fun readBook(player: Player) {
        advance(player, SPOKE_TO_HUDON, READ_BOOK)
        player.overlays.open(BaxtorianBook())
    }

    fun searchBookcase(player: Player) {
        if (stage(player) < SPOKE_TO_HUDON) player.sendMessage("You search the books but find nothing of interest.")
        else find(player, BOOK, "You find a book named 'Book on Baxtorian'.")
    }

    fun searchGolrieCrate(player: Player) {
        if (stage(player) !in READ_BOOK until COMPLETE) player.sendMessage("You search the crate but find nothing of interest.")
        else find(player, GOLRIE_KEY, "You search the crate and find a large key.")
    }

    fun searchCoffin(player: Player) {
        if (stage(player) == COMPLETE) player.sendMessage("You find nothing of interest in the coffin.")
        else find(player, ASHES, "You take the urn of ashes and close the coffin.")
    }

    fun searchChest(player: Player) {
        if (hasAmulet(player)) player.sendMessage("You search the chest but find nothing.")
        else find(player, AMULET, "You search the chest and find a small amulet.")
    }

    fun searchDungeonCrate(player: Player) = find(player, DUNGEON_KEY, "You search the crate and find a large key.")

    private fun find(player: Player, id: Int, message: String) {
        if (player.inventory.contains(id)) {
            player.sendMessage("You find nothing else of interest.")
            return
        }
        if (!player.inventory.hasSpaceFor(Item(id))) {
            player.sendMessage("You need a free inventory slot to take it.")
            return
        }
        player.inventory.add(id)
        player.sendMessage(message)
    }

    fun talkAlmera(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        when (stage(player)) {
            0 -> chat.npc(ALMERA, "Hello there. It's nice to see an outsider for a change.",
                "Are you busy? I have a problem.")
                .options("I'm afraid I'm in a rush.", {
                    it.newDialogue().npc(ALMERA, "Oh, never mind.").open()
                }, ACCEPT, {
                    it.newDialogue().npc(ALMERA, "It's my son Hudon. He's looking for hidden treasure",
                        "in the river, and the poor lad can't even swim.")
                        .player("I could go and take a look for you if you like?")
                        .npc(ALMERA, "Would you? You can use the small raft out back.",
                            "Be careful. The current downstream is very strong.")
                        .onLastOpen { p -> if (near(p, npc)) advance(p, 0, STARTED) }.open()
                })
            STARTED -> chat.npc(ALMERA, "Hello, brave adventurer. Have you seen my boy yet?")
            SPOKE_TO_HUDON -> chat.player("I saw Hudon, but he refused to come home with me.")
                .npc(ALMERA, "He's back now, drenched to the bone!", "Why not visit the tourist centre south of the falls?")
            else -> chat.npc(ALMERA, "How's your treasure hunt going?",
                "You can use the raft again. Try not to crash it this time!")
        }
        chat.open()
    }

    fun talkHudon(player: Player, npc: Npc, afterRaft: Boolean = false) {
        val chat = player.newDialogue()
        when (stage(player)) {
            0 -> chat.npc(HUDON, "What do you want?")
            STARTED -> chat.player("Hello. Are you all right? Your mum sent me to find you.")
                .npc(HUDON, if (afterRaft) "It looks like you're the one who needs help." else "I'll go home when I find the treasure.",
                    "I know you're looking for the treasure too.")
                .player("Where is this treasure you talk of?")
                .npc(HUDON, "If I told you, you'd take it all for yourself.")
                .player("Maybe I could help.")
                .npc(HUDON, "I'm fine alone.")
                .onLastOpen { if (near(it, npc, if (afterRaft) 6 else 3)) advance(it, STARTED, SPOKE_TO_HUDON) }
            COMPLETE -> chat.npc(HUDON, "You stole my treasure. I saw you!")
                .player("I'll make sure it goes to a good cause.")
            else -> chat.npc(HUDON, "I'll find that treasure soon, just you wait and see.")
        }
        chat.open()
    }

    fun talkGolrie(player: Player, npc: Npc) {
        val chat = player.newDialogue()
        if (stage(player) !in READ_BOOK until COMPLETE || flags(player) and OPENED_GOLRIE_DOOR == 0 ||
            !player.inventory.contains(GOLRIE_KEY)) {
            chat.npc(GOLRIE, "I'm staying in here until the goblins leave.",
                "They keep trying to steal my family's heirlooms.").open()
            return
        }
        chat.player("Hello, is your name Golrie?")
            .npc(GOLRIE, "That's me. The goblins are after my family's heirlooms.",
                "My grandad gave me all sorts of old junk.")
            .player("Could I take this old pebble?")
            .npc(GOLRIE, "Oh, that? Yes, have it. It's just some old elven junk.")
            .npc(GOLRIE, "Thanks for the key. I'll wait here until the goblins give up.")
            .onLastOpen {
                if (!near(it, npc) || !it.inventory.remove(Item(GOLRIE_KEY))) return@onLastOpen
                if (!it.inventory.contains(PEBBLE)) it.inventory.add(PEBBLE)
                setFlag(it, GOLRIE_FLAG)
                it.sendMessage("You give Golrie the key.")
            }
            .open()
    }

    private fun near(player: Player, npc: Npc, distance: Int = 3): Boolean =
        player.isAlive && npc.state == EntityState.ACTIVE && player.z == npc.z &&
            player.position.isWithinDistance(npc.position, distance)

    /**
     * Lets players leave Golrie's room freely and requires each player entering to use their own key.
     */
    fun crossGolrieDoor(player: Player, door: GameObject, keyed: Boolean) {
        if (door.position == golrieDoor && player.actions.first(GolrieCrossing::class.java) == null) {
            player.submitAction(GolrieCrossing(player, door, keyed))
        }
    }

    /**
     * Keeps the passage blocked while the gate swings open for one player.
     *
     * @author lare96
     */
    private class GolrieCrossing(player: Player, door: GameObject,
                                 private val keyed: Boolean) : DoorPassageAction(player, door, golrieDoorType) {
        override fun checkAccess(entering: Boolean): Boolean {
            if (!entering) return true
            if (keyed && mob.inventory.contains(GOLRIE_KEY) && stage(mob) in READ_BOOK until COMPLETE) return true
            mob.sendMessage("The gate is locked.")
            return false
        }

        override fun onPassage(entering: Boolean) {
            if (entering) {
                setFlag(mob, OPENED_GOLRIE_DOOR)
                mob.sendMessage("The key fits the gate.")
            }
        }
    }

    /**
     * Opens the chamber door for one player and allows visitors to leave freely.
     */
    fun crossPuzzleDoor(player: Player, door: GameObject) {
        if (door.position != puzzleDoor && door.position != raisedDoor) {
            QuestDoors.cross(player, door)
        } else if (player.actions.first(PuzzleCrossing::class.java) == null) {
            player.submitAction(PuzzleCrossing(player, door))
        }
    }

    /**
     * Checks each player's quest progress and key before entering Baxtorian's chamber.
     *
     * @author lare96
     */
    private class PuzzleCrossing(player: Player, door: GameObject) : DoorPassageAction(player, door, puzzleDoorType) {
        private val doorPosition = door.position

        override fun checkAccess(entering: Boolean): Boolean {
            if (mob.y > doorPosition.y) return true
            val current = stage(mob)
            if (current >= if (doorPosition == raisedDoor) RAISED_ROOM else ENTERED_PUZZLE) return true
            if (doorPosition == puzzleDoor && current == ENTERED_DUNGEON && mob.inventory.contains(DUNGEON_KEY)) {
                return true
            }
            mob.sendMessage("The door is locked.")
            return false
        }

        override fun onPassage(entering: Boolean) {
            val northward = mob.y <= doorPosition.y
            if (doorPosition == puzzleDoor && northward) {
                if (stage(mob) == ENTERED_DUNGEON) {
                    advance(mob, ENTERED_DUNGEON, ENTERED_PUZZLE)
                    mob.sendMessage("The key fits the lock.")
                }
                if (stage(mob) >= RAISED_ROOM) {
                    world.scheduleOnce(1) {
                        if (mob.isAlive && mob.position == puzzleDoor.translate(0, 1)) {
                            mob.move(raisedDoor.translate(0, 1))
                        }
                    }
                }
            } else if (doorPosition == raisedDoor && !northward) {
                world.scheduleOnce(1) {
                    if (mob.isAlive && mob.position == raisedDoor) mob.move(puzzleDoor)
                }
            }
        }
    }

    fun placeRune(player: Player, pillar: GameObject, rune: Int, slot: Int) {
        val pillarIndex = pillars.indexOf(pillar.position)
        val runeIndex = runes.indexOf(rune)
        if (pillarIndex < 0 || runeIndex < 0) return
        if (stage(player) < ENTERED_PUZZLE) {
            player.sendMessage("You need to enter the chamber through its locked door with the key first.")
            return
        }
        if (stage(player) != ENTERED_PUZZLE) return
        if (placed(player, pillarIndex, runeIndex)) {
            player.sendMessage("You remember putting that type of rune there.")
            return
        }
        if (!player.inventory.remove(slot, Item(rune))) return
        setFlag(player, runeFlag(pillarIndex, runeIndex))
        player.sendMessage("The rune stone disappears in a puff of smoke.")
    }

    fun placeAmulet(player: Player, obj: GameObject, slot: Int) {
        if (obj.position != statue || stage(player) != ENTERED_PUZZLE || !player.inventory.contains(slot, AMULET)) return
        if (flags(player) and ALL_RUNES != ALL_RUNES) {
            player.sendMessage("You hear a rumble and a large boulder hits you on the head!")
            player.damage(20)
            return
        }
        if (!player.inventory.remove(slot, Item(AMULET))) return
        advance(player, ENTERED_PUZZLE, RAISED_ROOM)
        player.sendMessage("You place the amulet on the statue. The ground rises before you!")
        player.move(Position(2603, 9914))
    }

    fun takeTreasure(player: Player, obj: GameObject) {
        if (obj.position != raisedChalice && obj.position != lowerChalice) return
        if (stage(player) == COMPLETE) {
            player.sendMessage("The chalice only contains some old ashes.")
            return
        }
        player.sendMessage("You hear the gushing of water.")
        Entrances.sequence(player, null, { player.sendMessage("Water floods into the cavern.") }, null, {
            if (player.state == EntityState.ACTIVE && player.isAlive) {
                player.move(WaterfallApproach.RIVERSIDE)
                player.sendMessage("You are washed downstream but feel lucky to be alive.")
            }
        })
    }

    fun pourAshes(player: Player, obj: GameObject, slot: Int) {
        if (obj.position != raisedChalice) return
        if (stage(player) == COMPLETE) {
            player.sendMessage("The chalice only contains some old ashes.")
            return
        }
        if (stage(player) != RAISED_ROOM || !player.inventory.contains(slot, ASHES)) return
        if (player.inventory.computeRemainingSize() < 5) {
            player.sendMessage("You need five free inventory slots to accept the reward.")
            return
        }
        if (!player.inventory.hasSpaceForAll(reward)) {
            player.sendMessage("You don't have room for all the treasure.")
            return
        }
        if (!progress.complete(player, RAISED_ROOM)) return
        player.inventory.remove(slot, Item(ASHES))
        player.inventory.add(Item(EMPTY_URN))
        reward.forEach { player.inventory.add(it) }
        player.attack.experience += REWARD_XP
        player.strength.experience += REWARD_XP
        player.sendMessage("You pour the ashes into the chalice and take the Treasure of Baxtorian.")
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Waterfall Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, DIAMOND))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("13,750 Strength XP", 12151)
                plr.sendText("13,750 Attack XP", 12152)
                plr.sendText("2 Diamonds", 12153)
                plr.sendText("2 Gold Bars", 12154)
                plr.sendText("40 Mithril Seeds", 12155)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                0 -> {
                    append("@dbl@I can start this quest by speaking to @dre@Almera@dbl@ in her house|@dbl@next to the @dre@Baxtorian Falls@dbl@.||")
                    append("@dbl@I need to be able to fight @dre@Level 84 Giants@dbl@.")
                }
                STARTED -> {
                    append("@dbl@I spoke to @dre@Almera@dbl@ in a house close to the Baxtorian|@dbl@waterfall. Her son was missing so I offered to help find|")
                    append("@dbl@him. The boy, @dre@Hudon's@dbl@ looking for treasure in the|@dbl@waterfall.")
                }
                SPOKE_TO_HUDON -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@dbl@I found Hudon a short raft ride down the river. He is|@dbl@convinced there is treasure here somewhere. Maybe I|")
                    append("@dbl@need to do a little research.")
                }
                READ_BOOK -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@dbl@The book also mentions @dre@Glarial's tomb@dbl@ and a pebble, it|@dbl@appears that the pebble is used to enter the tomb.|")
                    if ((flags(player) and GOLRIE_FLAG != 0)) {
                        append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.")
                    } else {
                        append("@dbl@From what I understand @dre@Glarial's pebble@dbl@ was hidden in a|@dbl@cave under the @dre@Tree Gnome Village@dbl@ by @dre@Golrie's@dbl@ ancestors.")
                    }
                }
                ENTERED_TOMB -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@str@The book also mentions Glarial's tomb and a pebble, it|@str@appears that the pebble is used to enter the tomb.|")
                    append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.||")
                    append("@str@I have managed to enter the tomb of Glarial.")
                    if (player.inventory.contains(ASHES) && player.inventory.computeAmountForId(295) < 1) {
                        append("|@dbl@I found Glarial's Urn within the tomb.|@dbl@I should keep looking to see what else I can find.")
                    }
                    if (player.inventory.contains(295)) {
                        append("|@str@There must be something that will help me down here.")
                        append("||@dbl@Inside the tomb I found Glarial's amulet and|@dbl@ashes. I wonder if I can find my way into|")
                        append("@dbl@Baxtorian's home through the waterfall?")
                    } else {
                        append("|@dbl@There must be something that will help me down here.")
                    }
                }
                ENTERED_DUNGEON -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@str@The book also mentions Glarial's tomb and a pebble, it|@str@appears that the pebble is used to enter the tomb.|")
                    append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.||")
                    append("@str@I have managed to enter the tomb of Glarial.||")
                    append("@dbl@Inside the tomb I found @dre@Glarial's Amulet@dbl@ and used it to|@dbl@enter @dre@Baxtorian Falls@dbl@. I should look around and see if I|")
                    append("@dbl@can find the treasure.")
                }
                ENTERED_PUZZLE -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@str@The book also mentions Glarial's tomb and a pebble, it|@str@appears that the pebble is used to enter the tomb.|")
                    append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.||")
                    append("@str@I have managed to enter the tomb of Glarial.||")
                    append("@str@Inside the tomb I found Glarial's Amulet and used it to|@str@enter Baxtorian Falls.||")
                    append("@dbl@I found a @dre@Chalice@dbl@ within @dre@Baxtorian Falls@dbl@ which looks like it|@dbl@contains @dre@Baxtorian's Treasure@dbl@. However, it is floating out|")
                    append("@dbl@of reach. I'll need to work out how to get to it.")
                }
                RAISED_ROOM -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@str@The book also mentions Glarial's tomb and a pebble, it|@str@appears that the pebble is used to enter the tomb.|")
                    append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.||")
                    append("@str@I have managed to enter the tomb of Glarial.||")
                    append("@str@Inside the tomb I found Glarial's Amulet and used it to|@str@enter Baxtorian Falls.||")
                    append("@dbl@I found a @dre@Chalice@dbl@ within @dre@Baxtorian Falls@dbl@ which looks like it|@dbl@contains @dre@Baxtorian's Treasure@dbl@. The @dre@Chalice@dbl@ was floating|")
                    append("@dbl@out of reach but I worked out how to raise the floor to get|@dbl@to it. Now I just need to retrieve the treasure from it.")
                }
                COMPLETE -> {
                    append("@str@I spoke to Almera in a house close to the Baxtorian|@str@waterfall. Her son was missing so I offered to help find|")
                    append("@str@him. The boy, Hudon's looking for treasure in the waterfall.||")
                    append("@str@I found Hudon a short raft ride down the river. He is|@str@convinced there is treasure here somewhere. Maybe I|")
                    append("@str@need to do a little research.||")
                    append("@str@I found a book in the tourist office about Baxtorian. The|@str@book tells of a sad love story about 2 elf lovers. It ends|")
                    append("@str@with Baxtorian withdrawing to his home under the waterfall|@str@after his wife dies. It is told that only Glarial could enter|")
                    append("@str@their home.||")
                    append("@str@The book also mentions Glarial's tomb and a pebble, it|@str@appears that the pebble is used to enter the tomb.|")
                    append("@str@From what I understand Glarial's pebble was hidden in a|@str@cave under the Tree Gnome Village by Golrie's ancestors.||")
                    append("@str@I have managed to enter the tomb of Glarial.||")
                    append("@str@Inside the tomb I found Glarial's Amulet and used it to|@str@enter Baxtorian Falls.||")
                    append("@str@I found a Chalice within Baxtorian Falls which contained|@str@Baxtorian's Treasure. The Chalice was floating out of reach|")
                    append("@str@but I worked out how to raise the floor to get to it. I then|@str@managed to obtain the treasure by swapping it for Glarial's|")
                    append("@str@Ashes.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface("Waterfall Quest")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
