/* Mechanics and journal adapted from LostCityRS/Content quest_zombiequeen at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.shiloVillage

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.junglePotion.JunglePotion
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
 * Stores the revision-377 stages, investigation clues and Nazastarool's defeated forms.
 *
 * @author lare96
 */
object ShiloVillage {
    const val MOSOL = 500
    const val ZADIMUS = 501
    const val RASHILIYIA = 506
    const val JOURNAL_BUTTON = 7376

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val FOUND_MOUND = 2
    const val SEARCHED_MOUND = 3
    const val DUG_MOUND = 4
    const val LIT_MOUND = 5
    const val ROPED_MOUND = 6
    const val ENTERED_TEMPLE = 7
    const val LEFT_TEMPLE = 8
    const val ENTERED_BERVIRIUS = 9
    const val KEY_USED = 10
    const val ENTERED_WITH_BEADS = 11
    const val OFFERED_BONES = 12
    const val RETRIEVED_REMAINS = 14
    const val COMPLETE = 15
    const val TRUFITUS_FIRST_FOLLOW_UP = 16
    const val TRUFITUS_LAST_FOLLOW_UP = 17

    const val BELT = 625
    const val PLAQUE = 606
    const val TATTERED = 607
    const val CRUMPLED = 608
    const val REMAINS = 609
    const val ZADIMUS_REMAINS = 610
    const val CRYSTAL = 611
    const val SHARD = 604
    const val KEY = 605
    const val BEADS = 616
    const val IVORY = 618
    const val POMMEL = 623
    const val NOTES = 624
    const val SPADE = 952
    const val ROPE = 954
    const val CHISEL = 1755
    const val BRONZE_WIRE = 1794
    const val BONES = 526
    const val TORCH = 594
    const val UNLIT_TORCH = 596
    const val TINDERBOX = 590
    const val REWARD_XP = 3875.0
    val lights = setOf(32, 33, TORCH)
    val burialGround = Position(2796, 3088)

    private val progress = QuestProgress(PersistentVarp.SHILO_VILLAGE, COMPLETE, 2, TRUFITUS_LAST_FOLLOW_UP)

    /**
     * The native investigation and encounter flags.
     *
     * @author lare96
     */
    enum class Clue(private val bit: Int) {
        RAFT(0), PLAQUE(1), NOTES(2), CRYSTAL(3), DOOR(4), TATTERED(5), CRUMPLED(6),
        ZOMBIE(9), SKELETON(10), GHOST(11);

        val mask = 1 shl bit
    }

    val forms = listOf(Clue.ZOMBIE, Clue.SKELETON, Clue.GHOST)
    private const val BONES_SHIFT = 7
    private const val BONES_MASK = 3 shl BONES_SHIFT

    fun stage(player: Player) = progress.stage(player)

    fun complete(player: Player) = stage(player) >= COMPLETE

    fun canStart(player: Player) = JunglePotion.stage(player) >= JunglePotion.COMPLETE

    internal fun advance(player: Player, nextStage: Int): Boolean {
        if (!progress.advance(player, nextStage)) return false
        refresh(player)
        return true
    }

    fun hasClue(player: Player, clue: Clue) =
        player.varpManager.getValue(PersistentVarp.SHILO_VILLAGE_CLUES) and clue.mask != 0

    internal fun record(player: Player, clue: Clue) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, varps.getValue(id) or clue.mask)
    }

    internal fun bonesOffered(player: Player): Int =
        (player.varpManager.getValue(PersistentVarp.SHILO_VILLAGE_CLUES) and BONES_MASK) shr BONES_SHIFT

    internal fun setBonesOffered(player: Player, count: Int) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, (varps.getValue(id) and BONES_MASK.inv()) or (count shl BONES_SHIFT))
    }

    internal fun clearForms(player: Player) {
        val varps = player.varpManager
        val id = PersistentVarp.SHILO_VILLAGE_CLUES
        varps.setAndSendValue(id, varps.getValue(id) and forms.fold(0) { mask, clue -> mask or clue.mask }.inv())
    }

    fun wearingBeads(player: Player) = player.equipment.contains(BEADS)

    internal fun owns(player: Player, id: Int) =
        player.inventory.contains(id) || player.bank.contains(id) || player.equipment.contains(id)

    internal fun find(player: Player, id: Int, message: String): Boolean {
        if (owns(player, id)) return false
        if (!player.inventory.add(Item(id))) {
            player.sendMessage("You need a free inventory space.")
            return false
        }
        player.newDialogue().give(Item(id), message, false).open()
        return true
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || !player.inventory.contains(REMAINS) || !progress.complete(player, RETRIEVED_REMAINS)) return
        player.inventory.remove(Item(REMAINS))
        val crafting = player.skill(Skill.CRAFTING)
        crafting.experience += REWARD_XP
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.sendMessage("Congratulations! Quest complete!")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Shilo Village Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, BEADS))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("3,875 Crafting XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when {
            complete(player) -> 0x00ff00
            stage(player) == NOT_STARTED -> 0xff0000
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("Shilo Village")
        val stage = stage(player)
        if (stage == NOT_STARTED) {
            journal.addLine("@dbl@I can start by speaking to @dre@Mosol Rei@dbl@ near Shilo Village.")
            journal.addLine("@dbl@I need to complete @dre@Jungle Potion@dbl@ before he can help.")
            journal.addLine("@dbl@I will need @dre@32 Agility@dbl@ and @dre@20 Crafting@dbl@, and must")
            journal.addLine("@dbl@be able to defeat a @dre@level 86 monster@dbl@.")
            if (owns(player, BELT)) {
                journal.newLine()
                journal.addLine("@dbl@Mosol asked me to take his @dre@Wampum belt@dbl@ to @dre@Trufitus@dbl@.")
            }
        } else {
            journal.addLine("@str@I took Mosol Rei's belt to Trufitus to learn about")
            journal.addLine("@str@Rashiliyia and the attack on Shilo Village.")
            if (stage >= ENTERED_TEMPLE) journal.addLine("@str@I entered the ruins of Ah Za Rhoon.")
            if (hasClue(player, Clue.PLAQUE)) journal.addLine("@str@Trufitus translated the plaque about Zadimus.")
            if (hasClue(player, Clue.TATTERED)) journal.addLine("@str@A tattered scroll led me to Bervirius' tomb on Cairn Isle.")
            if (hasClue(player, Clue.CRUMPLED)) journal.addLine("@str@A crumpled scroll described a ward against Rashiliyia.")
            if (hasClue(player, Clue.NOTES)) journal.addLine("@str@I searched Bervirius' dolmen and copied its inscription.")
            if (hasClue(player, Clue.DOOR)) journal.addLine("@str@I found a door with a lock made of bone.")
            if (stage >= ENTERED_WITH_BEADS) journal.addLine("@str@My Beads of the Dead glowed in Rashiliyia's tomb.")
            if (stage >= OFFERED_BONES) journal.addLine("@str@I filled the three recesses in the skeletal door with bones.")
            if (stage >= RETRIEVED_REMAINS) journal.addLine("@str@I defeated Nazastarool\nand recovered Rashiliyia's remains.")
            journal.newLine()
            when (stage) {
                STARTED, FOUND_MOUND -> journal.addLine("@dbl@I must look for @dre@Ah Za Rhoon@dbl@ by the river.")
                SEARCHED_MOUND -> journal.addLine("@dbl@I should dig at the @dre@mound of earth@dbl@ with a spade.")
                DUG_MOUND -> journal.addLine("@dbl@I should drop a @dre@lit candle or torch@dbl@ into the fissure.")
                LIT_MOUND -> journal.addLine("@dbl@I need to secure a @dre@rope@dbl@ to the anchor in the fissure.")
                ROPED_MOUND -> journal.addLine("@dbl@I can follow the @dre@rope@dbl@ down into the cavern.")
                ENTERED_TEMPLE, LEFT_TEMPLE -> {
                    journal.addLine("@dbl@I should investigate the ruins\nand show @dre@Trufitus@dbl@ what I find.")
                    if (hasClue(player, Clue.TATTERED)) journal.addLine("@dbl@I should explore the @dre@tomb on Cairn Isle@dbl@.")
                }
                ENTERED_BERVIRIUS -> {
                    journal.addLine("@dbl@I need to find @dre@Rashiliyia's tomb@dbl@\nand examine the entrance.")
                    if (owns(player, ZADIMUS_REMAINS)) journal.addLine("@dbl@Zadimus needs to be buried in @dre@sacred ground@dbl@.")
                    if (owns(player, SHARD)) journal.addLine("@dbl@Zadimus told me he was the @dre@key@dbl@.")
                }
                KEY_USED -> journal.addLine("@dbl@I need to wear the @dre@Beads of the Dead@dbl@ at the ancient gate.")
                ENTERED_WITH_BEADS -> journal.addLine("@dbl@The skeletal door has three recesses for @dre@bones@dbl@.")
                OFFERED_BONES -> journal.addLine("@dbl@I should search the @dre@dolmen@dbl@ and defeat Nazastarool.")
                RETRIEVED_REMAINS -> journal.addLine("@dbl@I must lay the remains on @dre@Bervirius' dolmen@dbl@.")
                in COMPLETE..TRUFITUS_LAST_FOLLOW_UP -> {
                    journal.addLine("@str@I laid Rashiliyia to rest with her son Bervirius.")
                    journal.addLine("@red@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
