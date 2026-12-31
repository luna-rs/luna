// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.monksFriend

import api.predef.ext.playJingle
import api.predef.woodcutting
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saved story progress, hand-ins, journal and reward for Monk's Friend.
 *
 * @author lare96
 */
object MonksFriend {
    const val OMAD = 279
    const val CEDRIC = 280
    const val MONK = 281
    const val BLANKET = 90
    const val JUG = 1935
    const val WATER = 1937
    const val LOGS = 1511
    const val LAW_RUNE = 563
    const val JOURNAL_BUTTON = 7369

    const val NOT_STARTED = 0
    const val FIND_BLANKET = 10
    const val RETURNED_BLANKET = 20
    const val FIND_CEDRIC = 30
    const val FIND_WATER = 40
    const val GIVEN_WATER = 50
    const val FIX_CART = 60
    const val FIXED_CART = 70
    const val COMPLETE = 80

    val monastery = Position(2604, 3209)
    val cedric = Position(2614, 3259)
    val blanket = Position(2570, 9604)
    private const val TITLE = "Monk's Friend"
    private val reward = Item(LAW_RUNE, 8)
    private val progress = QuestProgress(PersistentVarp.MONKS_FRIEND, COMPLETE, 1)

    fun stage(player: Player) = progress.stage(player)

    internal fun advance(player: Player, expected: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || !progress.advance(player, expected + 10)) return false
        refresh(player)
        return true
    }

    /**
     * Transfers one ordinary inventory item only at the appropriate story stage.
     */
    internal fun deliver(player: Player, expected: Int, id: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || id !in player.inventory) return false
        if (!player.inventory.remove(id)) return false
        check(advance(player, expected))
        return true
    }

    internal fun finish(player: Player, omad: Npc) {
        if (!player.isAlive || stage(player) != FIXED_CART) return
        if (!player.inventory.hasSpaceFor(reward) ||
            player.inventory.computeAmountForId(LAW_RUNE) > Int.MAX_VALUE - reward.amount) {
            player.sendMessage("Make room for Brother Omad's law runes and speak to him again.")
            return
        }
        if (!progress.complete(player, FIXED_CART)) return
        check(player.inventory.add(reward))
        player.woodcutting.experience += 2000.0
        refresh(player)
        MonksFriendParty.celebrate(player, omad)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nMonk's Friend Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, LAW_RUNE))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("2,000 Woodcutting XP", 12151)
                plr.sendText("8 Law Runes", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        val color = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, color))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            when (stage) {
                NOT_STARTED -> {
                    append("@dbl@I can start this quest by speaking to @dre@Brother Omad@dbl@ in the|@dre@Monastery@dbl@ south of @dre@Ardougne")
                }
                FIND_BLANKET -> {
                    append("@dre@Brother Omad@dbl@ asked me to recover a @dre@child's blanket@dbl@.|@dbl@I need to find a @dre@secret cave@dbl@ that is hidden under a @dre@ring of")
                    append("|@dre@stones@dbl@ in the @dre@forest@dbl@ south of @dre@Ardougne")
                }
                RETURNED_BLANKET -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.")
                }
                FIND_CEDRIC -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.||")
                    append("@dbl@I agreed to find @dre@Brother Cedric@dbl@. He is somewhere in the|@dre@forest@dbl@ south of @dre@Ardougne")
                }
                FIND_WATER -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.||")
                    append("@str@I found Brother Cedric in the forest south of Ardougne.|")
                    append("@dbl@I need to take him a @dre@jug of water")
                }
                GIVEN_WATER, FIX_CART -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.||")
                    append("@str@I found Brother Cedric in the forest south of Ardougne. I|@str@sobered him up.|")
                    append("@dbl@He needs some @dre@wood@dbl@ for his cart")
                }
                FIXED_CART -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.||")
                    append("@str@I found Brother Cedric in the forest south of Ardougne. I|@str@sobered him up and I helped him fix his cart.|")
                    append("@dre@Brother Cedric@dbl@ said that I should tell @dre@Brother Omad@dbl@ that|@dbl@he is on the way.")
                }
                COMPLETE -> {
                    append("@str@Brother Omad asked me to recover a child's blanket.|@str@I found the secret cave and gave back the blanket.||")
                    append("@str@I found Brother Cedric in the forest south of Ardougne. I|@str@sobered him up and I helped him fix his cart.||")
                    append("@str@I had a party with the Monks. There were party balloons|@str@and we danced the night away!||")
                    append("@red@QUEST COMPLETE!")
                }
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
