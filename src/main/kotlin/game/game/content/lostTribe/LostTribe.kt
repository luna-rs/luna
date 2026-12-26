package game.content.lostTribe

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.goblinDiplomacy.GoblinDiplomacy
import game.content.questRewards.QuestRewards
import game.content.runeMysteries.RuneMysteries
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Varbit 532 drives the castle wall, Sigmund and Kazgar. Keep the investigation flags outside its eleven bits.
 *
 * @author lare96
 */
object LostTribe {
    const val SIGMUND = 2079
    const val MISTAG = 2084
    const val KAZGAR = 2085
    const val BROOCH = 5008
    const val BOOK = 5009
    const val KEY = 5010
    const val SILVERWARE = 5011
    const val TREATY = 5012
    const val RING = 2570
    const val JOURNAL = 13389
    const val WITNESS = 1
    const val REPORT = 2
    const val RUBBLE = 3
    const val TUNNEL = 4
    const val LIBRARY = 5
    const val VILLAGE = 6
    const val CONTACT = 7
    const val PEACE = 8
    const val THEFT = 9
    const val DELIVER = 10
    const val COMPLETE = 11
    const val CHEST = 1 shl 13
    const val SHORTCUT = 1 shl 19
    // Bits 11 and 15 are unused by the revision 377 client.
    private const val CONSULTED = 1 shl 11
    private const val PERMISSION = 1 shl 15
    private const val FOUND = 1 shl 14
    private val varp = PersistentVarp.LOST_TRIBE
    private val progress = QuestProgress(varp, COMPLETE, 1, COMPLETE, 0x7ff)

    fun stage(p: Player) = progress.stage(p)
    fun flag(p: Player, bit: Int) = p.varpManager.getValue(varp) and bit != 0
    fun mark(p: Player, bit: Int) = p.varpManager.setAndSendValue(varp, p.varpManager.getValue(varp) or bit)
    fun consulted(p: Player) = flag(p, CONSULTED)
    fun permission(p: Player) = flag(p, PERMISSION)
    fun found(p: Player) = flag(p, FOUND)

    fun qualified(p: Player) = GoblinDiplomacy.stage(p) == GoblinDiplomacy.COMPLETE &&
        RuneMysteries.stage(p) == RuneMysteries.COMPLETE && p.skill(Skill.MINING).staticLevel >= 17 &&
        p.skill(Skill.THIEVING).staticLevel >= 13 && p.skill(Skill.AGILITY).staticLevel >= 13

    fun advance(p: Player, expected: Int) {
        if (p.isAlive && expected in 0 until DELIVER && stage(p) == expected && progress.advance(p, expected + 1)) refresh(p)
    }

    fun consult(p: Player) {
        if (stage(p) == LIBRARY && p.inventory.contains(BROOCH)) mark(p, CONSULTED)
    }

    fun permit(p: Player) {
        if (stage(p) == CONTACT) mark(p, PERMISSION)
    }

    fun recover(p: Player, item: Int) {
        if (!p.isAlive) return
        when {
            p.inventory.contains(item) -> p.sendMessage("You already have it.")
            p.bank.contains(item) -> p.sendMessage("You have one in your bank.")
            QuestRewards.give(p, item) && item == SILVERWARE -> mark(p, FOUND)
        }
    }

    fun exchange(p: Player, old: Int, next: Int): Boolean {
        if (!p.isAlive || !p.inventory.contains(old) || !p.inventory.remove(old)) return false
        if (p.inventory.add(Item(next))) return true
        check(p.inventory.add(Item(old)))
        return false
    }

    fun finish(p: Player) {
        if (!p.isAlive || stage(p) != DELIVER || !p.inventory.contains(TREATY)) return
        if (!exchange(p, TREATY, RING)) return
        check(progress.complete(p, DELIVER))
        p.skill(Skill.MINING).let { it.experience += 3000.0 }
        refresh(p)
        p.playJingle(Jingles.QUEST_COMPLETE_1)
        p.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nThe Lost Tribe!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, BROOCH))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("3,000 Mining XP", 12151)
                plr.sendText("A ring of life", 12152)
                plr.sendText("Access to the", 12153)
                plr.sendText("Dorgeshuun mines", 12154)
                plr.sendText("", 12155)
            }
        })
    }

    fun refresh(p: Player) {
        val colour = when (stage(p)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        p.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(p: Player) {
        val stage = stage(p)
        val journal = QuestJournalInterface("The Lost Tribe")
        val steps = listOf(
            "Sigmund asked me about the cellar break-in.",
            "The cook saw a small figure with enormous eyes.",
            "The Duke let me investigate the cellar.",
            "I cleared the rubble in the east wall.",
            "I showed the Duke a brooch from the caves.",
            "I identified the mark of the Dorgeshuun.",
            "The generals taught me two goblin gestures.",
            "Mistag asked for peace with Lumbridge.",
            "The Duke needs his missing silverware.",
            "I exposed Sigmund and received a treaty.",
            "Lumbridge and the Dorgeshuun made peace."
        )
        steps.take(stage).forEach { journal.addLine("@str@$it") }
        val hint = when (stage) {
            0 -> "Speak to Sigmund upstairs in Lumbridge Castle.\nI need Goblin Diplomacy, Rune Mysteries,\n17 Mining, 13 Agility and 13 Thieving."
            WITNESS -> "Ask the castle cook what happened."
            REPORT -> "Tell Duke Horacio what the cook saw."
            RUBBLE -> "Use a pickaxe on the cellar rubble.\nBring a light source."
            TUNNEL -> if (p.inventory.contains(BROOCH)) "Show the brooch to the Duke."
                else "Find the brooch south-east of the hole."
            LIBRARY -> when {
                !consulted(p) -> "Show the brooch to Reldo in Varrock."
                p.inventory.contains(BOOK) -> "Read the goblin symbol book with the brooch."
                else -> "Search the bookcase west of Reldo."
            }
            VILLAGE -> "Ask the generals in Goblin Village for help."
            CONTACT -> if (permission(p)) "Bow to Mistag in the eastern mines.\nFollow the wall markings and avoid traps."
                else "Tell the Duke about the lost tribe."
            PEACE -> "Ask the Duke to call off the attack."
            THEFT -> when {
                p.inventory.contains(SILVERWARE) -> "Take the silverware to the Duke."
                flag(p, CHEST) -> "Search the crate in the H.A.M. hideout."
                p.inventory.contains(KEY) -> "Open Sigmund's chest near the Duke."
                else -> "Pick Sigmund's pocket for a key."
            }
            DELIVER -> "Deliver the peace treaty to Mistag.\nKazgar can lead me through the caves."
            else -> "@red@QUEST COMPLETE!"
        }
        journal.newLine()
        hint.lines().forEach { journal.addLine(it) }
        p.overlays.open(journal)
    }
}
