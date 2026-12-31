/* Mechanics adapted from LostCityRS/Content quest_squire at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.knightsSword

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.questRewards.QuestRewards.owns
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
 * Saved story stages, personal items and journal for The Knight's Sword.
 *
 * @author lare96
 */
object KnightsSword {
    const val THURGO = 604
    const val VYVIN = 605
    const val SQUIRE = 606
    const val PORTRAIT = 666
    const val SWORD = 667
    const val BLURITE = 668
    const val PIE = 2325
    const val IRON_BAR = 2351
    const val CLOSED_CUPBOARD = 2271
    const val OPEN_CUPBOARD = 2272
    const val JOURNAL_BUTTON = 7346
    const val STARTED = 1
    const val SPOKE_TO_RELDO = 2
    const val GAVE_PIE = 3
    const val SPOKE_TO_THURGO = 4
    const val SEEK_PORTRAIT = 5
    const val SEEK_MATERIALS = 6
    const val COMPLETE = 7
    const val MINING_LEVEL = 10

    private const val TITLE = "The Knight's Sword"
    private const val SMITHING_EXPERIENCE = 12_725.0
    private val progress = QuestProgress(PersistentVarp.KNIGHTS_SWORD, COMPLETE, 1)
    val cupboard = Position(2984, 3336, 2)

    fun watcher(player: Player, tile: Position = player.position) =
        player.world.locator.findNpcs(tile, 1) { it.id == VYVIN && it.z == tile.z && it.isAlive }.firstOrNull()

    fun stage(player: Player) = progress.stage(player)

    fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    fun exchange(player: Player, from: Int, to: Int, item: Int): Boolean {
        if (stage(player) != from || !player.inventory.remove(Item(item))) return false
        return advance(player, from, to)
    }

    fun makeSword(player: Player): Boolean {
        if (stage(player) != SEEK_MATERIALS || SWORD in player.inventory) return false
        return player.inventory.updateAll(listOf(Item(SWORD)), listOf(Item(BLURITE), Item(IRON_BAR, 2)))
    }

    fun finish(player: Player) {
        if (SWORD !in player.inventory || !progress.complete(player, SEEK_MATERIALS)) return
        player.inventory.remove(Item(SWORD))
        player.skill(Skill.SMITHING).addExperience(SMITHING_EXPERIENCE)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Knight's Sword Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, SWORD))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("12,725 Smithing XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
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
            if (stage == 0) {
                append("@dbl@I can start this quest by talking to the @dre@Squire @dbl@in the|")
                append("@dbl@courtyard of the @dre@White Knights's Castle@dbl@.|")
                if (player.skill(Skill.MINING).staticLevel < 10) {
                    append("@dbl@I need a mining level of @dre@10|")
                } else {
                    append("@str@I have a mining level of 10|")
                }
                append("@dbl@I would have an advantage if I had a combat level of @dre@20.")
                return@buildString
            }
            append("@str@I told the Squire I would help him to replace the sword he had|")
            append("@str@lost. It could only be made by an Imcando dwarf.|")
            if (stage == STARTED) {
                append("@dbl@The Squire suggests I speak to @dre@Reldo @dbl@in the @dre@Varrock Palace|")
                append("@dre@Library @dbl@for information about the @dre@Imcando Dwarves.")
                return@buildString
            }

            if (stage == SPOKE_TO_RELDO) {
                append("@dbl@Reldo couldn't give me much information about the @dre@Imcando|")
                append("@dbl@except a few live on the @dre@southern peninsula of Asgarnia,|")
                append("@dbl@they dislike strangers, and LOVE @dre@redberry pies.")
                return@buildString
            }
            append("@str@I found an Imcando dwarf named Thurgo thanks to|")
            append("@str@information provided by Reldo. He wasn't very talkative|")
            append("@str@until I gave him a Redberry pie, which he gobbled up.|")
            if (stage == GAVE_PIE) {
                append("@dbl@He will help me now I have gained his trust through @dre@pie.")
                return@buildString
            }

            if (stage == SPOKE_TO_THURGO) {
                append("@dre@Thurgo @dbl@needs a @dre@picture of the sword @dbl@before he can help.|")
                append("@dbl@I should probably ask the @dre@Squire @dbl@about obtaining one.")
                return@buildString
            }

            if (stage == SEEK_PORTRAIT) {
                append("@str@Turgo needed a picture of the sword to replace.|")
                append("@dbl@The Squire told me about a @dre@portrait @dbl@of Sir Vyvin's father|")
                append("@dbl@which has a @dre@picture of the sword @dbl@in @dre@Sir Vyvin's room.|")
                return@buildString
            }
            append("@str@Turgo needed a picture of the sword before he could start|")
            append("@str@work on a replacement. I took him a portrait of it.|")
            if (stage == SEEK_MATERIALS) {
                if (player.inventory.contains(SWORD) || player.bank.contains(SWORD) || player.equipment.contains(SWORD)) {
                    append("@str@Thurgo has now smithed me a replica of Sir Vyvin's sword.|")
                    append("@dbl@I should return it to the @dre@Squire @dbl@for my @dre@reward.")
                } else {
                    append("@dbl@According to @dre@Thurgo @dbl@to make a @dre@replica sword @dbl@he will need @dre@two|")
                    append("@dre@Iron Bars @dbl@and some @dre@Blurite Ore@dbl@. @dre@Blurite Ore @dbl@can only be|")
                    append("@dbl@found @dre@deep in the caves below Thurgo's house@dbl@. I should|")
                    append("@dbl@prepare myself to fend off Ice giants.")
                }
                return@buildString
            }
            append("@str@After bringing Thurgo two iron bars and some blurite ore|")
            append("@str@he made me a fine replica of Sir Vyvin's sword, which I|")
            append("@str@returned to the Squire for a reward.||")
            append("@red@QUEST COMPLETE!")
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
