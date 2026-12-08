/*
 * Adapted from LostCityRS/Content, quest_elemental_workshop at
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. See LICENSE.txt.
 */
package game.content.elementalWorkshop

import api.predef.crafting
import api.predef.ext.playJingle
import api.predef.mining
import api.predef.smithing
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The Elemental Workshop story. Its native varp also stores the independently usable machinery.
 *
 * @author lare96
 */
object ElementalWorkshop {
    const val BOOK = 2886
    const val KEY = 2887
    const val KNIFE = 946
    const val BOOKCASE = 3389
    const val DOWNSTAIRS = 3415
    const val UPSTAIRS = 3416
    const val JOURNAL = 7459
    const val LEVEL = 20

    const val READ = 1 shl 1
    const val CUT = READ or (1 shl 2)
    // Bit 8 records keyed story progress while the wall remains open to ordinary travel.
    const val UNLOCKED = CUT or (1 shl 8)
    const val ENTERED = UNLOCKED or (1 shl 13)
    private const val COMPLETION_BIT = 1 shl 20
    const val COMPLETE = ENTERED or COMPLETION_BIT
    private const val INCOMPLETE_MASK = COMPLETION_BIT - 1
    private const val QUEST_XP = 5_000.0

    val bookcase = Position(2716, 3481)
    val wall = Position(2710, 3495)
    val stairs = Position(2710, 3497)
    val workshopEntrance = Position(2716, 9888)
    val exit = Position(2714, 9887)

    private val progress = QuestProgress(PersistentVarp.ELEMENTAL_WORKSHOP, COMPLETE, 1, stageMask = COMPLETE)

    fun stage(player: Player): Int =
        if (settings(player) and COMPLETION_BIT != 0) COMPLETE else progress.stage(player)

    internal fun settings(player: Player): Int = player.varpManager.getValue(PersistentVarp.ELEMENTAL_WORKSHOP)

    internal fun updateSettings(player: Player, newValue: Int) {
        player.varpManager.setAndSendValue(PersistentVarp.ELEMENTAL_WORKSHOP, newValue)
    }

    fun searchBookcase(player: Player) {
        if (player.inventory.contains(BOOK)) {
            player.sendMessage("You search the bookcase but find nothing of interest.")
        } else if (give(player, BOOK)) {
            player.sendMessage("You find a book titled 'The elemental shield'.")
        }
    }

    fun readBook(player: Player) {
        if (stage(player) == 0 && progress.advance(player, READ)) refresh(player)
        player.sendMessage("The book has an introduction and an instruction section.")
        player.overlays.open(ElementalShieldBook())
    }

    fun cutBook(player: Player) {
        if (stage(player) == 0 || player.inventory.contains(KEY)) {
            player.sendMessage("You don't want to damage the book.")
            return
        }
        if (!give(player, KEY)) return
        if (stage(player) == READ) progress.advance(player, CUT)
        player.sendMessage("You find a small battered key inside the spine of the book.")
    }

    fun unlockedWall(player: Player) {
        if (stage(player) == CUT) progress.advance(player, UNLOCKED)
    }

    fun climbedDown(player: Player) {
        if (stage(player) == UNLOCKED) progress.advance(player, ENTERED)
    }

    internal fun give(player: Player, itemId: Int): Boolean {
        val item = Item(itemId)
        if (player.inventory.hasSpaceFor(item)) {
            player.inventory.add(item)
            return true
        }
        player.sendMessage("You don't have enough room in your inventory.")
        return false
    }

    internal fun finish(player: Player) {
        if (stage(player) != ENTERED || !player.inventory.contains(BOOK) || !progress.complete(player, ENTERED)) return
        player.crafting.addExperience(QUEST_XP)
        player.smithing.addExperience(QUEST_XP)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nElemental Workshop Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, WorkshopMachinery.SHIELD))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("5,000 Crafting XP", 12151)
                plr.sendText("5,000 Smithing XP", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when {
            settings(player) > INCOMPLETE_MASK -> 0x00ff00
            stage(player) > 0 -> 0xffff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("Elemental Workshop")
        val current = stage(player)
        fun line(text: String) = journal.addLine(text)
        if (current == 0) {
            line("@dbl@I can start this quest by reading a @dre@book@dbl@ in Seers' Village.")
            journal.newLine()
            line("@dbl@Minimum requirements:")
            for (skill in listOf(player.mining, player.smithing, player.crafting)) {
                val colour = if (skill.staticLevel >= LEVEL) "@str@" else "@dre@"
                line(colour + "Level $LEVEL " + skill.name)
            }
        } else {
            line("@str@I found a battered book in a house in Seers' Village.")
            line("@str@It tells of a magical ore and a workshop built to shape it.")
            journal.newLine()
            if (current >= CUT) line("@str@I cut the book's spine and found a key under its binding.")
            when (current) {
                READ -> line("@dbl@Perhaps there is a clue hidden in the book's binding.")
                CUT -> line("@dbl@Where is the workshop and how do I get in?")
                UNLOCKED -> {
                    line("@str@I unlocked a secret door in the Seers' Village smithy.")
                    line("@dbl@I should go down the staircase behind the wall.")
                }
                ENTERED -> {
                    line("@str@I entered the workshop beneath the smithy.")
                    if (WorkshopMachinery.flag(player, WorkshopMachinery.WATER_FLOWING)) {
                        line("@str@I started the waterwheel in the northern room.")
                    }
                    if (WorkshopMachinery.flag(player, WorkshopMachinery.BELLOWS_FIXED)) {
                        line("@str@I repaired the bellows in the eastern room.")
                    }
                    if (WorkshopMachinery.flag(player, WorkshopMachinery.FURNACE_LIT)) {
                        line("@str@I lit the furnace with lava from the trough.")
                    }
                    journal.newLine()
                    if (player.inventory.contains(WorkshopMachinery.BAR)) {
                        line("@str@I have a bar of elemental metal.")
                        line("@dbl@I can use the workbench and the book to make a shield.")
                    } else {
                        line("@dbl@I should get the machinery working and smelt some ore.")
                    }
                }
                COMPLETE -> {
                    line("@str@I explored the workshop and made an Elemental shield.")
                    journal.newLine()
                    line("@red@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
