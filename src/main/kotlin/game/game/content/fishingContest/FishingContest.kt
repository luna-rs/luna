package game.content.fishingContest

import api.predef.ext.playJingle
import api.predef.fishing
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The Fishing Contest story and reward, adapted from Lost City Content revision
 * 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
 *
 * @author lare96
 */
object FishingContest {
    const val JOURNAL_BUTTON = 7359
    const val AUSTRI = 232
    const val VESTRI = 3679
    const val PASS = 27
    const val TROPHY = 26
    const val REQUIRED_FISHING = 10

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val WILLOW = 2
    const val PIPES = 3
    const val WON = 4
    const val COMPLETE = 5
    const val REWARD_XP = 2437.0
    private const val TITLE = "Fishing Contest"

    val dwarves = mapOf(VESTRI to Position(2820, 3487), AUSTRI to Position(2877, 3483))
    private val progress = QuestProgress(PersistentVarp.FISHING_CONTEST, COMPLETE, 1)

    fun stage(player: Player): Int = progress.stage(player)

    internal fun hasAnywhere(player: Player, id: Int): Boolean = id in player.inventory || id in player.bank

    internal fun start(player: Player, dwarf: Int) {
        if (stage(player) != NOT_STARTED || !player.isAlive) return
        if (!hasAnywhere(player, PASS) && !player.inventory.add(PASS)) {
            player.newDialogue().npc(dwarf, "Make room for the competition pass first.").open()
            return
        }
        advance(player, STARTED)
        player.newDialogue().npc(dwarf, "Here is our competition pass. Go to Hemenster and do us proud!").open()
    }

    internal fun advance(player: Player, stage: Int) {
        if (progress.advance(player, stage)) refresh(player)
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || TROPHY !in player.inventory || !progress.complete(player, WON)) return
        player.inventory.remove(TROPHY)
        player.fishing.let { it.experience += REWARD_XP }
        player.sendMessage("You give the Hemenster fishing trophy to the dwarf.")
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\n$TITLE!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 180, TROPHY))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("2,437 Fishing XP", 12151)
                for (line in 12152..12155) plr.sendText("", line)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        when (stage(player)) {
            NOT_STARTED -> {
                journal.addLine("@dbl@I can speak to the @dre@dwarves@dbl@ at either tunnel entrance")
                journal.addLine("@dbl@on @dre@White Wolf Mountain@dbl@ to start this quest.")
                val colour = if (player.fishing.staticLevel >= REQUIRED_FISHING) "@str@" else "@dre@"
                journal.addLine("${colour}I need level 10 Fishing to catch fish in the contest.")
            }
            COMPLETE -> {
                journal.addLine("@str@I won the Hemenster Fishing Contest for the dwarves.")
                journal.addLine("@str@I used garlic to drive away the Sinister Stranger and")
                journal.addLine("@str@caught a giant carp. I brought the trophy to a dwarf.")
                journal.newLine()
                journal.addLine("@dre@QUEST COMPLETE!")
            }
            WON -> {
                journal.addLine("@str@I won the Hemenster Fishing Contest.")
                journal.addLine("@dbl@I should take the @dre@fishing trophy@dbl@ to a dwarf")
                journal.addLine("@dbl@by the tunnel under @dre@White Wolf Mountain@dbl@.")
            }
            else -> {
                journal.addLine("@str@A dwarf asked me to win the Hemenster Fishing Contest.")
                journal.newLine()
                if (!HemensterContest.inRound(player)) {
                    journal.addLine("@dbl@I can enter the contest by speaking to @dre@Bonzo@dbl@.")
                    journal.addLine("@dbl@The entry fee is @dre@5 coins@dbl@.")
                } else {
                    val landmark = if (stage(player) == PIPES) "the pipes" else "the willow tree"
                    journal.addLine("@dbl@My fishing spot is beside @dre@$landmark@dbl@.")
                    journal.addLine("@dbl@I need to catch the biggest fish and show @dre@Bonzo@dbl@.")
                }
            }
        }
        player.overlays.open(journal)
    }
}