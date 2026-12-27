package game.content.fightArena

import api.predef.ext.*
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Fight Arena's revision-377 arenaquest stages, including the optional General Khazard ending.
 *
 * @author lare96
 */
object FightArena {
    const val JOURNAL = 7358
    const val STARTED = 1
    const val ARMOURED = 2
    const val THIRSTY = 3
    const val KEYS_GIVEN = 5
    const val RESCUED = 6
    const val OGRE_DEAD = 8
    const val JAILED = 9
    const val SCORPION_DEAD = 10
    const val BOUNCER_DEAD = 11
    const val FREE = 12
    const val GENERAL_DEAD = 13
    const val COMPLETE = 14
    const val VICTORIOUS = 15

    const val LADY = 264
    const val GUARD = 254
    const val BARMAN = 259
    const val JEREMY = 265
    const val SON = 266
    const val JUSTIN = 267
    const val HENGRAD = 263
    const val OGRE = 270
    const val SCORPION = 271
    const val BOUNCER = 269
    const val GENERAL = 258
    const val HELMET = 74
    const val ARMOUR = 75
    const val KEYS = 76
    const val BREW = 77
    const val CHEST = 75
    const val OPEN_CHEST = 76
    const val CELL = 80

    private val progress = QuestProgress(PersistentVarp.FIGHT_ARENA, COMPLETE, 2, lastStage = VICTORIOUS)

    fun stage(player: Player) = progress.stage(player)

    fun completed(player: Player) = stage(player) >= COMPLETE

    internal fun advance(player: Player, from: Int, to: Int): Boolean {
        if (stage(player) != from || !progress.advance(player, to)) return false
        refresh(player)
        return true
    }

    internal fun reward(player: Player) {
        val ending = stage(player)
        if (ending != FREE && ending != GENERAL_DEAD) return
        val coins = Item(995, 1000)
        if (!player.inventory.hasSpaceFor(coins)) {
            player.sendMessage("Make room for 1,000 coins and speak to Lady Servil again.")
            return
        }
        if (!progress.complete(player, ending)) return
        if (ending == GENERAL_DEAD) progress.advance(player, VICTORIOUS)
        player.inventory.add(coins)
        player.skill(Skill.ATTACK).addExperience(12_175.0)
        player.skill(Skill.THIEVING).addExperience(2_175.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Fight Arena Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, coins.id))
                plr.sendText("2 Quest Points", 12150)
                plr.sendText("12,175 Attack XP", 12151)
                plr.sendText("2,175 Thieving XP", 12152)
                plr.sendText("1,000 Coins", 12153)
                for (row in 12154..12155) plr.sendText("", row)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE, VICTORIOUS -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    internal fun journal(player: Player) {
        val journal = QuestJournalInterface("Fight Arena")
        val stage = stage(player)
        if (stage == 0) {
            journal.addLine("@dbl@Speak to @dre@Lady Servil@dbl@ north-west of Port Khazard.")
            journal.addLine("@dbl@I must be ready to defeat Bouncer in the arena.")
        } else {
            journal.addLine("@str@I agreed to rescue Lady Servil's husband and son.")
            if (stage >= ARMOURED) journal.addLine("@str@I found a Khazard guard's disguise.")
            if (stage >= KEYS_GIVEN) journal.addLine("@str@I traded Khali brew for the guard's keys.")
            if (stage >= RESCUED) journal.addLine("@str@I freed Jeremy and followed him into the arena.")
            if (stage >= OGRE_DEAD) journal.addLine("@str@I saved Justin from the ogre.")
            if (stage >= JAILED) journal.addLine("@str@Khazard sent me to the cells.")
            if (stage >= SCORPION_DEAD) journal.addLine("@str@I defeated the Khazard Scorpion.")
            if (stage >= BOUNCER_DEAD) journal.addLine("@str@I killed Bouncer.")
            if (stage >= FREE) journal.addLine("@str@General Khazard released the Servils.")
            if (stage == GENERAL_DEAD || stage == VICTORIOUS) journal.addLine("@str@I defeated General Khazard.")
            journal.newLine()
            journal.addLine(when (stage) {
                STARTED -> "@dbl@Search the chest in the north-east guardhouse."
                ARMOURED -> "@dbl@Wear the helmet and armour and talk to the jail guard."
                THIRSTY -> "@dbl@Buy Khali brew at the pub for 5 coins for the guard."
                KEYS_GIVEN -> "@dbl@Use the cell keys on Jeremy's cell gate."
                RESCUED -> "@dbl@Defeat the ogre attacking Justin in the arena."
                OGRE_DEAD -> "@dbl@Speak to Jeremy in the arena."
                JAILED -> "@dbl@Talk to Hengrad in jail and fight the scorpion."
                SCORPION_DEAD -> "@dbl@Defeat General Khazard's hound, Bouncer."
                BOUNCER_DEAD -> "@dbl@Speak to General Khazard about the Servils."
                FREE -> "@dbl@Fight Khazard or leave and return to Lady Servil."
                GENERAL_DEAD -> "@dbl@Return to Lady Servil for my reward."
                else -> "@dre@QUEST COMPLETE!"
            })
        }
        player.overlays.open(journal)
    }
}
