package game.content.fishingContest

import api.predef.ext.playJingle
import api.predef.fishing
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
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
                plr.sendText("You have completed the\\nFishing Competition Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 180, TROPHY))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("2,437 Fishing XP", 12151)
                plr.sendText("Access to the", 12152)
                plr.sendText("White Wolf Mountain Tunnel", 12153)
                for (id in 12154..12155) plr.sendText("", id)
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
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                NOT_STARTED -> {
                    append("@dbl@I can start this quest by speaking to the @dre@Dwarves@dbl@ at the|@dbl@tunnel entrances on either side of @dre@White Wolf Mountain@dbl@.|")
                    if (player.skill(Skill.FISHING).staticLevel < 10) {
                        append("@dre@I must have level 10 fishing.")
                    } else {
                        append("@str@I must have level 10 fishing.")
                    }
                }
                STARTED -> {
                    append("@str@The Dwarves will let me use the tunnel through White Wolf|@str@Mountain if I can win the Hemenster Fishing Competition.|")
                    append("@dbl@They gave me a @dre@Fishing Contest Pass@dbl@ to enter the contest.|@dbl@I need to bring them back the @dre@Hemenster Fishing Trophy")
                }
                WILLOW -> {
                    append("@str@The Dwarves will let me use the tunnel through White Wolf|@str@Mountain if I can win the Hemenster Fishing Competition.|")
                    append("@dbl@My @dre@fishing spot@dbl@ in the contest is @dre@next to the willow tree|@dbl@I need to catch the @dre@biggest fish@dbl@ to win!")
                }
                PIPES -> {
                    append("@str@The Dwarves will let me use the tunnel through White Wolf|@str@Mountain if I can win the Hemenster Fishing Competition.|")
                    append("@dbl@My @dre@fishing spot@dbl@ in the contest is @dre@next to the pipes|@dbl@I need to catch the @dre@biggest fish@dbl@ to win!")
                }
                WON -> {
                    append("@str@The Dwarves will let me use the tunnel through White Wolf|@str@Mountain if I can win the Hemenster Fishing Competition.|")
                    append("@str@I easily won the contest by catching some Giant Carp.|")
                    append("@dbl@I should take the @dre@Trophy@dbl@ back to the @dre@Dwarf@dbl@ at the side of|@dre@White Wolf Mountain@dbl@ and claim my @dre@reward")
                }
                COMPLETE -> {
                    append("@dbl@The Dwarves wanted me to earn their friendship by|@dbl@winning the Hemenster Fishing Competition.|")
                    append("@dbl@I scared away a vampire with some garlic and easily won the|@dbl@contest by catching some Giant Carp.|")
                    append("@dbl@As a reward for getting the Fishing Competition Trophy the|@dbl@Dwarves will let me use their tunnel to travel quickly and|")
                    append("@dbl@safely under White Wolf Mountain anytime I wish.||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
