package game.content.zogreFleshEaters

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.junglePotion.JunglePotion
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter


/**
 * Revision 377 uses the low five bits of varp 455 for the journal and the remaining bits for scenery and evidence.
 *
 * @author lare96
 */
object ZogreFleshEaters {
    const val JOURNAL_BUTTON = 13356
    const val COMPLETE = 13
    private val progress = QuestProgress(PersistentVarp.ZOGRE_FLESH_EATERS, COMPLETE, 1, COMPLETE, 31)
    private val objectives = listOf(
        "Speak to Grish west of Jiggig. I need Jungle Potion, 30 Ranged, 4 Smithing and 8 Herblore.",
        "Find the ogre guard at the barricade east of Grish.",
        "Search the skeleton and lectern in the north-west tomb. Open the coffin with a knife. Take the page and prism to Zavistic at the Wizards' Guild.",
        "Question Sithik upstairs north of the Wizards' Guild.",
        "Search the three cupboards. Match the page to the book. Sketch Sithik on papyrus with charcoal. Show the tankard and portrait to the Dragon Inn bartender. Bring the signed portrait, tankard and both incriminating books to Zavistic.",
        "Put Zavistic's potion into Sithik's tea.",
        "Question the transformed Sithik about the curse.",
        "Tell Grish that the curse cannot be lifted.",
        "Search the stand in the lower tomb and defeat Slash Bash.",
        "Take the ogre artefact back to Grish."
    )

    fun stage(player: Player) = progress.stage(player)

    fun canStart(player: Player) = JunglePotion.stage(player) >= JunglePotion.COMPLETE &&
        player.skill(Skill.RANGED).staticLevel >= 30 && player.skill(Skill.SMITHING).staticLevel >= 4 &&
        player.skill(Skill.HERBLORE).staticLevel >= 8

    fun advance(player: Player, next: Int) {
        if (stage(player) + 1 == next && progress.advance(player, next)) refresh(player)
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun finish(player: Player) {
        if (!player.inventory.contains(4818) || !progress.complete(player, 9)) return
        player.inventory.remove(4818)
        for (skill in listOf(Skill.RANGED, Skill.FLETCHING, Skill.HERBLORE)) {
            player.skill(skill).let { it.experience += 2000.0 }
        }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nZogre Flesh Eaters!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 220, 4818))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("2,000 Ranged XP", 12151)
                plr.sendText("2,000 Fletching XP", 12152)
                plr.sendText("2,000 Herblore XP", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("Zogre Flesh Eaters")
        val current = stage(player)
        if (current == COMPLETE) {
            journal.addLine("@str@I exposed Sithik and returned the artefact to Grish.")
            journal.addLine("@red@QUEST COMPLETE!")
        } else {
            if (current > 0) journal.addLine("@str@I agreed to help Grish investigate the undead.")
            if (current >= 3) journal.addLine("@str@Zavistic recognised the necromancer's spell.")
            if (current >= 5) journal.addLine("@str@I proved Sithik was behind the curse.")
            if (current >= 7) journal.addLine("@str@The curse will outlast the ogres.")
            for (line in objectives[current.coerceAtMost(9)].split(". ")) {
                var remaining = line
                while (remaining.length > 53) {
                    val split = remaining.lastIndexOf(' ', 53)
                    journal.addLine("@dbl@" + remaining.take(split))
                    remaining = remaining.drop(split + 1)
                }
                journal.addLine("@dbl@$remaining")
            }
        }
        player.overlays.open(journal)
    }
}
