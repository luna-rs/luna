package game.content.runeMysteries

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Rune Mysteries story progress, journal and completion.
 *
 * @author lare96
 */
object RuneMysteries {
    const val JOURNAL_BUTTON = 7335
    const val AIR_TALISMAN = 1438
    const val RESEARCH_PACKAGE = 290
    const val RESEARCH_NOTES = 291

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val TALISMAN_DELIVERED = 2
    const val PACKAGE_RECEIVED = 3
    const val PACKAGE_DELIVERED = 4
    const val NOTES_RECEIVED = 5
    const val COMPLETE = 6

    private val progress = QuestProgress(PersistentVarp.RUNE_MYSTERIES, COMPLETE, 1)

    fun stage(player: Player): Int = progress.stage(player)

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun advance(player: Player, next: Int) {
        if (progress.advance(player, next)) refresh(player)
    }

    internal fun finish(player: Player) {
        if (!player.inventory.contains(RESEARCH_NOTES) || !progress.complete(player, NOTES_RECEIVED)) return
        // The notes occupy the slot needed for the returned talisman.
        player.inventory.remove(RESEARCH_NOTES)
        player.inventory.add(AIR_TALISMAN)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Rune Mysteries Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, AIR_TALISMAN))
                plr.sendText("${progress.questPoints} Quest Point", 12150)
                plr.sendText("Runecrafting skill", 12151)
                plr.sendText("Air talisman", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to @dre@Duke Horacio of|@dre@Lumbridge@dbl@, upstairs in @dre@Lumbridge Castle@dbl@")
            } else if (stage == STARTED) {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.|")
                append("@dbl@I need to find the @dre@Head Wizard@dbl@ and give him the @dre@Talisman")
            } else if (stage == TALISMAN_DELIVERED) {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.|")
                append("@str@I gave the Talisman to the Head Wizard of the Tower and|@str@agreed to help him with his research into rune stones.|")
                append("@dbl@I should talk to the @dre@Head Wizard@dbl@ again")
            } else if (stage == PACKAGE_RECEIVED) {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.||")
                append("@str@I gave the Talisman to the Head Wizard of the Tower and|@str@agreed to help him with his research into rune stones.|")
                append("@dbl@I should take this @dre@Research Package@dbl@ to @dre@Aubury@dbl@ in @dre@Varrock")
            } else if (stage == PACKAGE_DELIVERED) {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.|")
                append("@str@I gave the Talisman to the Head Wizard of the Tower and|@str@agreed to help him with his research into rune stones.|")
                append("@str@I took the research package to Varrock and delivered it.|")
                append("@dbl@I should speak to @dre@Aubury@dbl@ again when he has finished|@dbl@examining the @dre@research package@dbl@ I have delivered him.")
            } else if (stage == NOTES_RECEIVED) {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.|")
                append("@str@I gave the Talisman to the Head Wizard of the Tower and|@str@agreed to help him with his research into rune stones.|")
                append("@str@I took the research package to Varrock and delivered it.|")
                append("@str@Aubury was interested in the research package and gave|@str@me his own research notes to deliver to Sedridor.|")
                append("@dbl@I should take the @dre@notes@dbl@ to @dre@Sedridor@dbl@ and see what he says")
            } else {
                append("@str@I spoke to Duke Horacio and he showed me a strange|@str@talisman that had been found by one of his subjects.|")
                append("@str@I agreed to take it to the Wizards' Tower, South West of|@str@Lumbridge for further examination by the wizards.|")
                append("@str@I gave the Talisman to the Head Wizard of the Tower and|@str@agreed to help him with his research into rune stones.|")
                append("@str@I took the research package to Varrock and delivered it.|")
                append("@str@Aubury was interested in the research package and gave|@str@me his own research notes to deliver to Sedridor.|")
                append("@str@I delivered the notes to Sedridor. As a thank you|@str@for my help, he granted me permission to use the Rune|@str@Essence Mine whenever I please.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Rune Mysteries")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
