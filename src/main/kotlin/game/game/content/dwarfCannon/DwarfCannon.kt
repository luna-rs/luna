/* Adapted from LostCityRS/Content quest_mcannon at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.dwarfCannon

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.dwarfMulticannon.DwarfMulticannon.AMMO_MOULD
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
 * Saves the Black Guard assignments and the individual railing and cannon repairs.
 *
 * @author lare96
 */
object DwarfCannon {
    const val COMMANDER = 208
    const val CHILD = 207
    const val REMAINS = 0
    const val TOOLKIT = 1
    const val NOTES = 3
    const val RAILING = 14
    const val JOURNAL_BUTTON = 7356

    const val REPAIR_RAILINGS = 1
    const val CHECK_TOWER = 2
    const val FIND_CAVE = 3
    const val RESCUE_CHILD = 4
    const val REPORT_RESCUE = 5
    const val INSPECT_CANNON = 6
    const val REPAIR_CANNON = 7
    const val REPORT_REPAIR = 8
    const val VISIT_ENGINEER = 9
    const val RETURN_SUPPLIES = 10
    const val COMPLETE = 11

    const val PLAIN_RAILING = 14
    const val FIRST_BROKEN_RAILING = 15
    const val SHED_DOOR = 4
    const val BROKEN_CANNON = 5
    const val CHILD_CRATE = 1
    const val CANNONBALL = 2

    val commander = Position(2571, 3463)
    val engineer = Position(3011, 3453)
    val remains = Position(2567, 3444, 2)
    val shedDoor = Position(2576, 3461)
    val brokenCannon = Position(2577, 3461)
    val caveEntrance = Position(2622, 3392)
    val caveExit = Position(2621, 9796)
    val childCrate = Position(2571, 9850)
    val childSpawn = Position(2571, 9851)
    val railings = mapOf(
        15 to Position(2556, 3475), 16 to Position(2558, 3472), 17 to Position(2557, 3464),
        18 to Position(2559, 3462), 19 to Position(2564, 3460), 20 to Position(2572, 3460)
    )

    const val ACCEPT_ASSIGNMENT = "Yeah, I'd love to help."
    const val ACCEPT_REPAIR = "Ok, I'll see what I can do."
    const val ACCEPT_ENGINEER = "Ok then, just for you!"
    const val ASK_ENGINEER = "The Dwarf Commander sent me."
    const val REPLACE_RAILING = "Try to replace the railing."

    val parts = listOf("Pipe", "Barrel", "Axle", "Shaft")

    private val progress = QuestProgress(PersistentVarp.DWARF_CANNON, COMPLETE, 1)
    private val supplies = listOf(NOTES, AMMO_MOULD)

    fun stage(player: Player) = progress.stage(player)

    fun repairedRailing(player: Player, objectId: Int): Boolean =
        hasRepair(player, objectId - FIRST_BROKEN_RAILING + 5)

    fun repairedPart(player: Player, part: Int): Boolean = hasRepair(player, part)

    fun hasSupplies(player: Player) = player.inventory.containsAll(NOTES, AMMO_MOULD)

    internal fun advance(player: Player, expected: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || !progress.advance(player, expected + 1)) return false
        refresh(player)
        return true
    }

    internal fun start(player: Player) {
        if (stage(player) != 0) return
        val railings = List(6) { Item(RAILING) }
        if (give(player, railings) && advance(player, 0)) {
            player.sendMessage("The Dwarf Commander gives you six railings.")
        }
    }

    internal fun giveReplacementRailing(player: Player) {
        if (stage(player) == REPAIR_RAILINGS && !player.inventory.contains(RAILING) && give(player, listOf(Item(RAILING)))) {
            player.sendMessage("The Dwarf Commander gives you another railing.")
        }
    }

    internal fun giveToolkit(player: Player, expected: Int) {
        if (stage(player) != expected) return
        if (!player.inventory.contains(TOOLKIT)) {
            if (!give(player, listOf(Item(TOOLKIT)))) return
            player.sendMessage("The Dwarf Commander gives you a tool kit.")
        }
        if (expected == REPORT_RESCUE) advance(player, REPORT_RESCUE)
    }

    internal fun giveSupplies(player: Player) {
        val stage = stage(player)
        if (stage !in VISIT_ENGINEER..RETURN_SUPPLIES) return
        val missing = supplies.filterNot { player.inventory.contains(it) }.map(::Item)
        if (missing.isNotEmpty()) {
            if (!give(player, missing)) return
            player.sendMessage("Nulodion gives you the supplies for the Commander.")
        }
        if (stage == VISIT_ENGINEER) advance(player, VISIT_ENGINEER)
    }

    internal fun reportRemains(player: Player) {
        if (player.inventory.contains(REMAINS) && advance(player, CHECK_TOWER)) {
            player.inventory.remove(REMAINS)
        }
    }

    fun canTakeRemains(player: Player): Boolean = stage(player) == CHECK_TOWER && !player.inventory.contains(REMAINS)

    internal fun enterCave(player: Player) {
        advance(player, FIND_CAVE)
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !hasSupplies(player) || !progress.complete(player, RETURN_SUPPLIES)) return

        for (id in supplies) player.inventory.remove(id)
        player.skill(Skill.CRAFTING).let { it.experience += 750.0 }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.sendMessage("You hand the Dwarf Commander the mould and Nulodion's notes.")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have finished the Dwarf Cannon Quest.", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 200, CANNONBALL))
                plr.sendText("${progress.questPoints} Quest Point", 12150)
                plr.sendText("750 Crafting XP", 12151)
                plr.sendText("Ability to use a", 12152)
                plr.sendText("Dwarf Multicannon", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    internal fun markRailing(player: Player, objectId: Int) {
        if (stage(player) != REPAIR_RAILINGS || repairedRailing(player, objectId) || !player.inventory.contains(RAILING)) return
        player.inventory.remove(RAILING)
        setRepair(player, objectId - FIRST_BROKEN_RAILING + 5)
    }

    internal fun markPart(player: Player, part: Int) {
        if (stage(player) != REPAIR_CANNON || repairedPart(player, part) || !player.inventory.contains(TOOLKIT)) return
        setRepair(player, part)
        player.skill(Skill.CRAFTING).let { it.experience += 1.2 }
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
                    append("@dbl@I can start this quest by speaking to the @dre@Commander|@dre@of the Black Watch@dbl@. He is defending an area @dre@north-|")
                    append("@dre@west of the Fishing Guild@dbl@ against @dre@goblin@dbl@ attack.")
                }
                REPAIR_RAILINGS -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    if ((5..10).all { hasRepair(player, it) }) {
                        append("@str@I have repaired all the broken railings,|@dbl@I should report back to the Commander.")
                    } else {
                        append("@dbl@My first task is to @dre@fix the broken railings|@dbl@in the dwarves defensive perimeter.")
                    }
                }
                CHECK_TOWER -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    if (player.inventory.contains(REMAINS)) {
                        append("@str@I went to the watchtower where I found some dwarf|@str@remains.|@dbl@I should take them back to @dre@the Commander@dbl@.")
                    } else {
                        append("@str@I have repaired all the broken railings,|@dbl@The Commander has asked me to check up on his|@dbl@guards at @dre@the watchtower@dbl@ to the South of his camp.")
                    }
                }
                FIND_CAVE -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I gave the remains to the Commander.|@dbl@He sent me to find the @dre@Goblin base@dbl@.")
                }
                RESCUE_CHILD -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I found the Goblin's base.|@dbl@Next I need to find the @dre@Dwarf child@dbl@.")
                }
                REPORT_RESCUE -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I have rescued the dwarf child and sent him back to the|@str@Commander.|@dbl@I need to @dre@speak to the Commander@dbl@ again.")
                }
                INSPECT_CANNON -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@dbl@The Commander has asked me to @dre@fix the multicannon@dbl@.")
                }
                REPAIR_CANNON -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@dbl@The Commander has asked me to @dre@fix the multicannon@dbl@.")
                }
                REPORT_REPAIR -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I've fixed the broken multicannon,|")
                    append("@dbl@I need to @dre@speak to the Commander@dbl@ again.")
                }
                VISIT_ENGINEER -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@dbl@The Commander asked me to find @dre@Nulodion the Cannon|@dre@Engineer@dbl@, he needs to know what @dre@ammunition the|@dre@multicannon@dbl@ fires.")
                }
                RETURN_SUPPLIES -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I've spoken to Nulodion,|@str@He gave me an ammo mould and notes,|")
                    append("@dbl@I need to @dre@speak to the Commander@dbl@ again.")
                }
                COMPLETE -> {
                    append("@str@I have spoken to the Commander, he recruited me|@str@into the Black Guard and asked me to help the dwarves.||")
                    append("@str@I've helped the dwarves keep out the Goblins, and found|@str@the remains of their friend.|")
                    append("@str@I fixed the cannon and got a mould for the Commander.|")
                    append("@dbl@I can now @dre@buy a multicannon@dbl@ from @dre@Nulodion@dbl@ as a reward.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface("Dwarf Cannon")
        journal.addText(text)
        player.overlays.open(journal)
    }

    private fun give(player: Player, items: List<Item>): Boolean {
        if (!player.isAlive) return false
        if (!player.inventory.hasSpaceForAll(items)) {
            player.sendMessage("You need more free inventory space.")
            return false
        }
        for (item in items) player.inventory.add(item)
        return true
    }

    private fun hasRepair(player: Player, bit: Int): Boolean =
        player.varpManager.getValue(PersistentVarp.DWARF_CANNON_REPAIRS) and (1 shl bit) != 0

    private fun setRepair(player: Player, bit: Int) {
        val varps = player.varpManager
        val current = varps.getValue(PersistentVarp.DWARF_CANNON_REPAIRS)
        varps.setAndSendValue(PersistentVarp.DWARF_CANNON_REPAIRS, current or (1 shl bit))
    }
}
