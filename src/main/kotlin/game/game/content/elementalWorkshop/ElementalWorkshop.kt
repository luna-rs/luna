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
import io.luna.game.model.mob.Skill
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
                plr.sendText("Ability to make", 12153)
                plr.sendText("Elemental Shields", 12154)
                plr.sendText("", 12155)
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
        val stage = stage(player)
        val text = buildString {
            if (stage == COMPLETE) {
                append("@str@I have found a battered book in a house in Seers Village.|@str@It tells of magic ore and a workshop created to fashion it.||")
                append("@str@After fixing up the old workshop machinery, collecting ore|@str@and smelting it I was able to create an Elemental Shield.||")
                append("@red@QUEST COMPLETE!")
            } else if (stage and ENTERED == ENTERED) {
                append("@str@I have found a battered book in a house in Seers Village.|@str@It tells of magic ore and a workshop created to fashion it.||")
                append("@str@Cutting open the spine of the book with a blade,|@str@I found a key hidden under the leather binding.||")
                append("@str@I have found a secret door in the Seers Village smithy.||")
                append("@str@Where is this workshop and how do I get in?||")
                if (WorkshopMachinery.flag(player, WorkshopMachinery.WATER_FLOWING)) {
                    append("@str@I managed to get the waterwheel in the northern water|@str@area going by turning some valves and pulling a lever.||")
                }
                if (WorkshopMachinery.flag(player, WorkshopMachinery.BELLOWS_FIXED)) {
                    append("@str@The bellows in the eastern air area are now fixed,|@str@I just needed to stitch some leather over that hole.||")
                }
                if (WorkshopMachinery.flag(player, WorkshopMachinery.FURNACE_LIT)) {
                    append("@str@I lit the furnace with lava taken from the trough,|@str@using the stone bowl I found.||")
                }
                if (player.inventory.contains(WorkshopMachinery.BAR)) {
                    append("@str@I have made a bar from the elemental ore.|")
                    append("@dbl@Now I just need to make something from it.||")
                    append("@dbl@All I need to do now is make the shield.|")
                } else {
                    append("@dbl@There is obviously lots to do here.")
                }
            } else if (stage and CUT == CUT) {
                append("@str@I have found a battered book in a house in Seers Village.|@str@It tells of magic ore and a workshop created to fashion it.||")
                append("@str@Cutting open the spine of the book with a blade,|@str@I found a key hidden under the leather binding.||")
                append("@dbl@Where is this workshop and how do I get in?")
            } else if (stage and READ != 0) {
                append("@str@I have found a battered book in a house in Seers Village.|@str@It tells of magic ore and a workshop created to fashion it.||")
                append("@dbl@Where is this workshop and how do I get in?")
            } else {
                append("@dbl@I can start this quest by reading a|@dre@book@dbl@ found in @dre@Seers village@dbl@.||")
                append("@dbl@Minimum requirements:|")
                if (player.skill(Skill.MINING).staticLevel < 20) {
                    append("@dre@Level 20 Mining|")
                } else {
                    append("@str@Level 20 Mining|")
                }
                if (player.skill(Skill.SMITHING).staticLevel < 20) {
                    append("@dre@Level 20 Smithing|")
                } else {
                    append("@str@Level 20 Smithing|")
                }
                if (player.skill(Skill.CRAFTING).staticLevel < 20) {
                    append("@dre@Level 20 Crafting")
                } else {
                    append("@str@Level 20 Crafting")
                }
            }
        }
        val journal = QuestJournalInterface("Elemental Workshop")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
