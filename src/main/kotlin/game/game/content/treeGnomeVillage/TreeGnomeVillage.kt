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
                listOf("2 Quest Points", "${numF(xp)} Attack XP", "A Gnome Amulet", "", "", "")
                    .forEachIndexed { index, line -> plr.sendText(line, 12150 + index) }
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
        val journal = QuestJournalInterface("Tree Gnome Village")
        val entries = listOf(
            "Speak to King Bolren in the Tree Gnome maze,\nwest of Port Khazard." to
                "King Bolren told me Khazard's troops had stolen\none of the village's three orbs of protection.",
            "Speak to Commander Montai north of the maze." to
                "Montai told me the orb was held in the stronghold\nnorth of the battlefield.",
            "Bring Montai six normal logs to fortify his defences." to
                "I brought Montai six logs for his battlements.",
            "Speak to Montai again about breaching the stronghold." to
                "The gnomes were ready to use their ballista\nto break down the enemy's defences.",
            "Find the three tracker gnomes and fire the\nballista at the stronghold." to
                "I used the trackers' coordinates to fire the ballista\nand breach the Khazard stronghold.",
            "Recover the orb from the Khazard stronghold." to
                "I climbed inside the breached stronghold\nand recovered the stolen orb of protection.",
            "Return the orb to King Bolren." to
                "I returned the orb, but Khazard's men had invaded\nthe village and stolen the other two orbs.",
            "Defeat the Khazard warlord north of the battlefield\nand recover the other orbs." to
                "I defeated the warlord and recovered the other orbs.",
            "Return the orbs to King Bolren." to
                "I returned the orbs to King Bolren, and the gnomes\nrestored them to the spirit tree."
        )
        for (index in 0..minOf(stage, entries.lastIndex)) {
            val (instruction, completed) = entries[index]
            journal.addLine(if (index < stage) "@str@$completed" else "@dbl@$instruction")
            journal.newLine()
        }
        if (stage == 0) journal.addLine("@dbl@I need to be able to defeat a level 112 Warlord.")
        if (stage == COMPLETE) journal.addLine("@dre@QUEST COMPLETE!")
        player.overlays.open(journal)
    }
}
