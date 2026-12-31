/* Mechanics adapted from LostCityRS/Content at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.princeAliRescue

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks the Prince Ali Rescue story, copied key and one-time reward.
 *
 * @author lare96
 */
object PrinceAliRescue {
    const val HASSAN = 923
    const val OSMAN = 924
    const val LEELA = 915
    const val NED = 918
    const val AGGIE = 922
    const val KELI = 919
    const val JOE = 916
    const val ALI = 920
    const val ALI_DISGUISED = 921

    const val COINS = 995
    const val SOFT_CLAY = 1761
    const val BRONZE_BAR = 2349
    const val KEY_PRINT = 2423
    const val BRONZE_KEY = 2418
    const val WOOL = 1759
    const val WIG = 2421
    const val BLONDE_WIG = 2419
    const val YELLOW_DYE = 1765
    const val SKIN_PASTE = 2424
    const val PINK_SKIRT = 1013
    const val ROPE = 954
    const val BEER = 1917
    const val ASHES = 592
    const val FLOUR = 1933
    const val REDBERRIES = 1951
    const val ONION = 1957
    const val BUCKET_OF_WATER = 1929
    const val JUG_OF_WATER = 1937

    const val STARTED = 10
    const val BRIEFED = 20
    const val PREPARED = 30
    const val JOE_DRUNK = 40
    const val KELI_TIED = 50
    const val ALI_RESCUED = 100
    const val COMPLETE = 110

    const val KEY_ORDERED = 1
    const val KEY_COLLECTED = 2
    const val KEY_REPLACEMENT_PRICE = 15

    const val JOURNAL_BUTTON = 7342
    const val CASH_REWARD = 700
    const val CELL_DOOR = 2881
    val cellDoorTile = Position(3123, 3243)
    val disguise = listOf(BLONDE_WIG, PINK_SKIRT, SKIN_PASTE)

    private val progress = QuestProgress(PersistentVarp.PRINCE_ALI_RESCUE, COMPLETE, 3)
    internal var Player.aliCellUnlocked by Attr.boolean().persist("prince_ali_cell_unlocked")

    fun stage(player: Player): Int = progress.stage(player)

    fun hasRescuedAli(player: Player): Boolean = stage(player) >= ALI_RESCUED

    fun keyStatus(player: Player): Int = player.varpManager.getValue(PersistentVarp.PRINCE_ALI_KEY_STATUS)

    internal fun setKeyStatus(player: Player, status: Int) {
        player.varpManager.setAndSendValue(PersistentVarp.PRINCE_ALI_KEY_STATUS, status)
    }

    internal fun advance(player: Player, expected: Int, next: Int) {
        if (stage(player) == expected && progress.advance(player, next)) refresh(player)
    }

    internal fun nearby(player: Player, npc: Npc): Boolean =
        npc.state == EntityState.ACTIVE && player.isAlive && player.position.isWithinDistance(npc.position, 3)

    internal fun helping(player: Player): Boolean = stage(player) in BRIEFED until ALI_RESCUED

    internal fun hasDisguiseAndKey(player: Player): Boolean =
        player.inventory.containsAll(BRONZE_KEY, BLONDE_WIG, PINK_SKIRT, SKIN_PASTE)

    internal fun hasKey(player: Player): Boolean =
        player.inventory.contains(BRONZE_KEY) || player.bank.contains(BRONZE_KEY)

    internal fun insideCell(position: Position): Boolean =
        position.z == cellDoorTile.z && position.x in 3121..3125 && position.y in 3240..3243

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun finish(player: Player) {
        if (stage(player) != ALI_RESCUED) return
        val coins = Item(COINS, CASH_REWARD)
        if (player.inventory.computeAmountForId(COINS) > Int.MAX_VALUE - CASH_REWARD ||
            !player.inventory.hasSpaceFor(coins)) {
            player.sendMessage("Make room in your inventory for Hassan's reward.")
            return
        }
        if (!progress.complete(player, ALI_RESCUED)) return
        player.inventory.add(coins)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.sendMessage("Congratulations! Quest complete!")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nPrince Ali Rescue Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, COINS))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                plr.sendText("$CASH_REWARD Coins", 12151)
                plr.sendText("Free use of the", 12152)
                plr.sendText("Al Kharid Toll Gate", 12153)
                for (id in 12154..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by speaking to @dre@Hassan@dbl@ in @dre@Al-Kharid|@dre@Palace@dbl@.")
            } else if (stage == STARTED) {
                append("@str@I started this quest by speaking to Hassan in Al-Kharid|@str@Palace. He told me I should speak to Osman the spy master.|")
                append("@dbl@I should go and speak to @dre@Osman@dbl@ for details on the quest.")
            } else if (stage == BRIEFED) {
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches. To do this I should:||")
                append("@dbl@Talk to @dre@Leela@dbl@ near @dre@Draynor Village@dbl@ for advice|")
                if (player.inventory.contains(BRONZE_KEY)) {
                    append("@str@I have a duplicate of the key with me|")
                } else {
                    append("@dbl@Get a duplicate of the key that is imprisoning the prince|")
                }
                if (player.inventory.contains(ROPE)) {
                    append("@str@I have some rope with me|")
                } else {
                    append("@dbl@Get some rope to tie up the Princes' kidnapper|")
                }
                if (player.inventory.contains(SKIN_PASTE)) {
                    append("@str@I have some skin paste with me|")
                } else {
                    append("@dbl@Get something to colour the Princes' skin as disguise|")
                }
                if (player.inventory.contains(PINK_SKIRT)) {
                    append("@str@I have a skirt suitable for a disguise with me|")
                } else {
                    append("@dbl@Get a skirt similar to his kidnapper as disguise|")
                }
                if (player.inventory.contains(BLONDE_WIG)) {
                    append("@str@I have a wig suitable for a disguise with me")
                } else {
                    append("@dbl@Get a Wig to help disguise the prince")
                }
            } else if (stage == PREPARED) {
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches.|")
                append("@dbl@Before I can free @dre@Prince Ali@dbl@, I need to deal with the @dre@Guard@gbl@. @dre@Leela@dbl@ suggested I speak with the @dre@Guard@dbl@ to try and|@dbl@determine any weaknesses he might have.|")
            } else if (stage == JOE_DRUNK) {
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches.|")
                append("@str@I also had to prevent the Guard from seeing what I was up|@str@to, by getting him drunk.|")
                append("@dbl@The last thing I need to do is deal with @dre@Lady Keli@dbl@.|@dre@Leela@dbl@ suggested I use some @dre@Rope@dbl@ to tie her up.")
            } else if (stage == KELI_TIED) {
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches.|")
                append("@str@I also had to prevent the Guard from seeing what I was up|@str@to, by getting him drunk.|")
                append("@str@With the guard disposed of, I used my rope to tie up Lady|@str@Keli in a cupboard, so I could disguise the Prince.|")
                append("@dbl@I can now free @dre@Prince Ali@dbl@. I'll need to make sure I|@dbl@give him his disguise when I do.")
            } else if (stage == ALI_RESCUED) {
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches.|")
                append("@str@I also had to prevent the Guard from seeing what I was up|@str@to, by getting him drunk.|")
                append("@str@With the guard disposed of, I used my rope to tie up Lady|@str@Keli in a cupboard, so I could disguise the Prince.|")
                append("@str@I then used a wig, a skirt and some skin paste to make the|@str@prince look like Lady Keli so he could escape to his|@str@freedom with Leela after unlocking his cell door.|")
                append("@dbl@I should return to @dre@Hassan@dbl@ to claim my reward.")
            } else {
                append("@str@I started this quest by speaking to Hassan in Al-Kharid|@str@Palace. He told me I should speak to Osman the spy master.|")
                append("@str@I should go and speak to Osman for details on the quest.|")
                append("@str@Prince Ali has been kidnapped but luckily the spy Leela|@str@has found he is being held near draynor village. I will|")
                append("@str@need to disguise the Prince and tie up his captor to free|@str@him from their clutches.|")
                append("@str@I also had to prevent the Guard from seeing what I was up|@str@to, by getting him drunk.|")
                append("@str@With the guard disposed of, I used my rope to tie up Lady|@str@Keli in a cupboard, so I could disguise the Prince.|")
                append("@str@I then used a wig, a skirt and some skin paste to make the|@str@prince look like Lady Keli so he could escape to his|@str@freedom with Leela after unlocking his cell door.|")
                append("@str@I returned to Al-Kharid where Hassan rewarded me for|@str@my work.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("The Rescue of Prince Ali")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
