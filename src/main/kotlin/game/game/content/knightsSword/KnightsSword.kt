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
                plr.sendText("You have completed The Knight's Sword!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, SWORD))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("12,725 Smithing XP", 12151)
                for (row in 12152..12155) plr.sendText("", row)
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
        val journal = QuestJournalInterface(TITLE)
        val stage = stage(player)
        if (stage == 0) {
            journal.addLine("@dbl@Speak to the @dre@Squire @dbl@in the courtyard of\n@dre@White Knights' Castle @dbl@to start the quest.")
            journal.addLine(if (player.skill(Skill.MINING).staticLevel >= MINING_LEVEL) "@str@I have 10 Mining."
                            else "@dbl@I will need @dre@10 Mining @dbl@to mine blurite.")
            journal.addLine("@dbl@Combat level @dre@20 @dbl@would help in the ice caves.")
        } else {
            journal.addLine("@str@I offered to help the Squire replace Sir Vyvin's lost sword.")
            if (stage >= SPOKE_TO_RELDO) journal.addLine("@str@Reldo told me about the Imcando dwarves.")
            if (stage >= GAVE_PIE) journal.addLine("@str@I earned Thurgo's trust with a redberry pie.")
            if (stage >= SEEK_PORTRAIT) journal.addLine("@str@The Squire told me where to find a picture.")
            if (stage >= SEEK_MATERIALS) journal.addLine("@str@I brought Thurgo a portrait of the sword.")
            journal.newLine()
            when (stage) {
                STARTED -> journal.addLine("@dbl@Ask @dre@Reldo @dbl@in the Varrock Palace library about the Imcando dwarves.")
                SPOKE_TO_RELDO -> journal.addLine("@dbl@Take a @dre@redberry pie @dbl@to @dre@Thurgo @dbl@on the southern coast of Asgarnia.")
                GAVE_PIE -> journal.addLine("@dbl@Ask @dre@Thurgo @dbl@to make a replacement sword.")
                SPOKE_TO_THURGO -> journal.addLine("@dbl@Ask the @dre@Squire @dbl@how to find a picture of the sword.")
                SEEK_PORTRAIT -> journal.addLine(
                    if (owns(player, PORTRAIT)) "@dbl@Take the @dre@portrait @dbl@to Thurgo."
                    else "@dbl@Search the @dre@cupboard @dbl@in Sir Vyvin's room when he is out of reach.")
                SEEK_MATERIALS -> {
                    if (owns(player, SWORD)) journal.addLine("@dbl@Return the replica sword to the @dre@Squire@dbl@.")
                    else {
                        journal.addLine("@dbl@Thurgo needs @dre@two iron bars @dbl@and @dre@one blurite ore@dbl@.")
                        journal.addLine("@dbl@Mine blurite in the caves below his house. Watch for ice giants.")
                    }
                }
                COMPLETE -> {
                    journal.addLine("@str@Thurgo made a replacement sword and I returned it to the Squire.")
                    journal.addLine("@red@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
