package game.content.templeOfIkov

import api.predef.ext.*
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saved Temple of Ikov stages and rewards from the Lost City revision-377 quest registry.
 *
 * @author lare96
 */
object TempleOfIkov {
    const val NOT_STARTED = 0
    const val STARTED = 10
    const val TRAP_DISABLED = 20
    const val LEVER_PULLED = 30
    const val WARRIOR_DEFEATED = 40
    const val WINELDA_SPOKEN = 50
    const val WINELDA_PAID = 60
    const val HELPING_ARMADYL = 70
    const val COMPLETED_ARMADYL = 80
    const val COMPLETED_LUCIEN = 90

    const val JOURNAL = 7378
    const val THIEVING_LEVEL = 42
    const val RANGED_LEVEL = 40
    const val LUCIEN_INN = 273
    const val LUCIEN_HOUSE = 272
    const val GUARDIAN_MALE = 274
    const val GUARDIAN_FEMALE = 275
    const val WINELDA = 276
    const val FIRE_WARRIOR = 277
    const val STAFF = 84
    const val LUCIEN_PENDANT = 86
    const val ARMADYL_PENDANT = 87

    private const val TITLE = "Temple of Ikov"
    private const val YEW_LONGBOW = 855
    private const val QUEST_POINTS = 1
    private val progress = QuestProgress(PersistentVarp.TEMPLE_OF_IKOV, COMPLETED_ARMADYL, QUEST_POINTS,
        lastStage = COMPLETED_LUCIEN)

    fun stage(player: Player): Int = progress.stage(player)

    fun completed(player: Player): Boolean = stage(player) >= COMPLETED_ARMADYL

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun completeForLucien(player: Player) {
        if (!player.inventory.contains(STAFF) || !progress.complete(player, WINELDA_PAID)) return
        progress.advance(player, COMPLETED_LUCIEN)
        player.inventory.remove(STAFF)
        reward(player, "Lucien")
    }

    internal fun completeForArmadyl(player: Player) {
        if (!progress.complete(player, HELPING_ARMADYL)) return
        reward(player, "Armadyl")
    }

    private fun reward(player: Player, faction: String) {
        player.skill(Skill.RANGED).addExperience(10_500.0)
        player.skill(Skill.FLETCHING).addExperience(8_000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Temple of Ikov for $faction!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, YEW_LONGBOW))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("10,500 Ranged XP", 12151)
                plr.sendText("8,000 Fletching XP", 12152)
                for (row in 12153..12155) plr.sendText("", row)
            }
        })
    }

    internal fun refresh(player: Player) {
        val stage = stage(player)
        val colour = when {
            stage == NOT_STARTED -> 0xff0000
            stage >= COMPLETED_ARMADYL -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    internal fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        val stage = stage(player)
        if (stage == NOT_STARTED) {
            journal.addLine("@dbl@I can start this quest by speaking to @dre@Lucien@dbl@ at")
            journal.addLine("@dbl@the @dre@Flying Horse Inn@dbl@ in Ardougne.")
            journal.newLine()
            journal.addLine("@dbl@I need @dre@42 Thieving@dbl@ and @dre@40 Ranged@dbl@.")
        } else {
            val colour = if (stage > STARTED) "@str@" else "@dbl@"
            journal.addLine("${colour}Lucien asked me to retrieve the Staff of Armadyl")
            journal.addLine("${colour}from the Temple of Ikov near Hemenster.")
            if (stage >= TRAP_DISABLED) journal.addLine("@str@I disarmed the trap in the Chamber of Fear.")
            if (stage >= LEVER_PULLED) journal.addLine("@str@I pulled the disarmed lever.")
            if (stage >= WARRIOR_DEFEATED) {
                journal.addLine("@str@I defeated the Fire Warrior with ice arrows.")
            }
            if (stage >= WINELDA_PAID) journal.addLine("@str@I brought Winelda twenty limpwurt roots.")
            journal.newLine()
            when (stage) {
                STARTED -> journal.addLine("@dbl@Search the lever in the @dre@Chamber of Fear@dbl@ for traps.")
                TRAP_DISABLED -> journal.addLine("@dbl@I should pull the lever now that it is safe.")
                LEVER_PULLED -> journal.addLine("@dbl@Find ice arrows and confront the Fire Warrior.")
                WARRIOR_DEFEATED -> journal.addLine("@dbl@I should speak to @dre@Winelda@dbl@ near the lava.")
                WINELDA_SPOKEN -> journal.addLine("@dbl@Winelda needs @dre@twenty limpwurt roots@dbl@ for her pot.")
                WINELDA_PAID -> {
                    if (player.inventory.contains(STAFF) || player.bank.contains(STAFF)) {
                        journal.addLine("@dbl@I have the staff. Lucien is at his house north of Varrock.")
                    } else {
                        journal.addLine("@dbl@I should find the Guardians and the Staff of Armadyl.")
                    }
                }
                HELPING_ARMADYL -> {
                    journal.addLine("@dbl@I agreed to help the Guardians of Armadyl.")
                    journal.addLine("@dbl@I must wear their pendant to defeat Lucien.")
                }
                COMPLETED_ARMADYL -> {
                    journal.addLine("@str@I defeated Lucien and banished him from this plane.")
                    journal.addLine("@dre@QUEST COMPLETE!")
                }
                COMPLETED_LUCIEN -> {
                    journal.addLine("@str@I delivered the Staff of Armadyl to Lucien.")
                    journal.addLine("@dre@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
