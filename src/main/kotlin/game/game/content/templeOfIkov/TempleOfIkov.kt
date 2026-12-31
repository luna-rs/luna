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
                plr.sendText("You have completed the\\nTemple of Ikov Quest for $faction!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, YEW_LONGBOW))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("10,500 Ranged XP", 12151)
                plr.sendText("8,000 Fletching XP", 12152)
                for (id in 12153..12155) plr.sendText("", id)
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
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest at the @dre@Flying Horse Inn@dbl@ in|")
                append("@dre@Ardougne@dbl@ by speaking to @dbl@Lucien||")
                append("@dbl@I must have:|")
                append("@dre@Level 42 thieving|")
                append("@dre@Level 40 ranged|")
                return@buildString
            }

            if (stage == STARTED) {
                append("@dre@Lucien@dbl@ has asked me to retrieve the @dre@Staff of Armadyl@dbl@ from|")
                append("@dbl@the @dre@Temple of Ikov@dbl@. The entrance is near @dre@Hemenster@dbl@. He has|")
                append("@dbl@given me a @dre@pendant@dbl@ so I can enter the @dre@chamber of fear.")
                return@buildString
            }
            append("@str@Lucien has asked me to retrieve the Staff of Armadyl from|")
            append("@str@the Temple of Ikov. The entrance is near Hemenster. He has|")
            append("@str@given me a pendant so I can enter the chamber of fear.|")
            if (stage == TRAP_DISABLED || stage == LEVER_PULLED) {
                append("@str@I have entered the chamber of fear. I found a trap on a|")
                append("@str@lever and have disabled it. I pulled the lever.|")
                append("@str@I have found some boots of lightness. I have entered the|")
                append("@str@Ice Cavern and found some arrows made of ice.")
                return@buildString
            }

            if (stage < COMPLETED_ARMADYL) {
                if (stage >= WARRIOR_DEFEATED) {
                    append("@str@I have entered the chamber of fear. I found a trap on a|")
                    append("@str@lever and have disabled it. I pulled the lever; I went into|")
                    append("@str@another chamber and was attacked by a Fire Warrior! I|")
                    append("@str@killed it using arrows made of ice and my trusty bow.|")
                }
                if (stage == WARRIOR_DEFEATED) {
                    return@buildString
                }
                if (stage == WINELDA_SPOKEN) {
                    append("|@dbl@My path is blocked by lava. @dre@Winelda@dbl@ will teleport me across|")
                    append("@dbl@if I first get her @dre@twenty limpwurt roots")
                    return@buildString
                }
                if (stage == WINELDA_PAID) {
                    append("|@str@My path was blocked by lava. Winelda teleported me across|")
                    append("@str@after I got her twenty limpwurt roots.|")
                }
                if (stage == HELPING_ARMADYL) {
                    append("|@dbl@I agreed to help the @dre@Guardians of Armadyl@dbl@, I will kill|")
                    append("@dre@Lucien@dbl@. The guardians gave me a @dre@pendant@dbl@ that I will need|")
                    append("@dbl@to enable me to attack him")
                } else if (STAFF in player.inventory || STAFF in player.bank || STAFF in player.equipment) {
                    append("|@dbl@I now have the staff. @dre@Lucien@dbl@ said that he would be staying|")
                    append("@dbl@in his @dre@house north of Varrock")
                }
                return@buildString
            }

            if (stage == COMPLETED_ARMADYL) {
                append("|@str@I agreed to help the Guardians of Armadyl. I killed|")
                append("@str@Lucien and banished him from this plane!|")
            } else if (stage == COMPLETED_LUCIEN) {
                append("|@str@I recovered the Staff of Armadyl from the Temple of Ikov.|")
                append("@str@Lucien was staying at his house north of Varrock. He said|")
                append("@str@that the staff had made him more powerful!|")
            }
            append("|@dre@QUEST COMPLETE!")
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
