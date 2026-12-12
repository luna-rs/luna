package game.content.mortton

import api.predef.crafting
import api.predef.ext.playJingle
import api.predef.herblore
import api.quest.QuestProgress
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saved story progress for the Mort'ton investigation. Ordinary village activities can run at any stage.
 *
 * @author lare96
 */
object ShadesOfMortton {
    const val TITLE = "Shades of Mort'ton"
    const val JOURNAL_BUTTON = 8969
    const val SHELF = 4062
    const val TABLE = 4064
    const val DIARY = 3395
    const val APOTHECARY = 638
    const val RAZMIRE_AFFLICTED = 1253
    const val RAZMIRE = 1254
    const val ULSQUIRE_AFFLICTED = 1251
    const val ULSQUIRE = 1252
    const val LOAR_SHADOW = 1240
    const val LOAR_SHADE = 1241

    const val UNSTARTED = 0
    const val READ_DIARY = 5
    const val MADE_SERUM = 10
    const val HUNTING = 15
    const val FIVE_SHADES = 40
    const val HELPED_RAZMIRE = 45
    const val HELPED_ULSQUIRE = 47
    const val LEARNED_ABOUT_TEMPLE = 50
    const val REPAIRING = 55
    const val CAN_LIGHT_ALTAR = 60
    const val BLESSED_OIL = 65
    const val MADE_PYRE_LOGS = 70
    const val LOADED_PYRE = 75
    const val CREMATED = 80
    const val COMPLETE = 85

    private const val SEARCHED_TABLE = 1 shl 8
    private val herbs = listOf(Item(203, 2), Item(1533))
    private val progress = QuestProgress(PersistentVarp.SHADES_OF_MORTTON, COMPLETE, 3)

    fun stage(player: Player) = progress.stage(player)

    fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (!player.isAlive || stage(player) != expected || !progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun searchShelf(player: Player) {
        if (DIARY in player.inventory || DIARY in player.bank) {
            player.sendMessage("You already have Herbi Flax's diary.")
        } else if (player.inventory.add(Item(DIARY))) {
            Entrances.itemBox(player, DIARY, "You find a diary among the supplies on the shelf.")
        } else {
            player.sendMessage("You need a free inventory space for the diary.")
        }
    }

    fun searchTable(player: Player) {
        if (hasFlag(player, SEARCHED_TABLE)) {
            player.sendMessage("There are no herbs left on the table.")
        } else if (player.inventory.computeRemainingSize() < 3 || !player.inventory.addAll(herbs)) {
            player.sendMessage("Make room for the three herbs on the table.")
        } else {
            setFlag(player, SEARCHED_TABLE)
            Entrances.itemBox(player, 203, "You find two tarromin herbs and some rogue's purse.")
        }
    }

    fun killedShade(player: Player) {
        val before = stage(player)
        if (before in HUNTING until FIVE_SHADES && advance(player, before, before + 5)) {
            player.sendMessage("You have defeated " + ((before + 5 - HUNTING) / 5) + " of the five Loar Shades.")
        }
    }

    fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, CREMATED)) return
        player.crafting.addExperience(2000.0)
        player.herblore.addExperience(2000.0)
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed Shades of Mort'ton!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, 3469))
                plr.sendText("3 Quest Points", 12150)
                plr.sendText("2,000 Crafting XP", 12151)
                plr.sendText("2,000 Herblore XP", 12152)
                for (line in 12153..12155) plr.sendText("", line)
            }
        })
    }

    fun refresh(player: Player) {
        val color = when (stage(player)) {
            UNSTARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, color))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        val stage = stage(player)
        for ((milestone, entry) in history) {
            if (stage >= milestone) journal.addLine("@str@$entry")
        }
        if (stage > UNSTARTED) journal.newLine()
        journal.addLine(when (stage) {
            in HUNTING until FIVE_SHADES -> "@dbl@I have defeated " + ((stage - HUNTING) / 5) +
                " of the five Loar Shades."
            else -> hints.entries.lastOrNull { it.key <= stage }?.value.orEmpty()
        })
        player.overlays.open(journal)
    }

    fun hasFlag(player: Player, flag: Int) =
        player.varpManager.getValue(PersistentVarp.MORTTON_FLAGS) and flag != 0

    fun setFlag(player: Player, flag: Int) {
        val varps = player.varpManager
        varps.setValue(PersistentVarp.MORTTON_FLAGS, varps.getValue(PersistentVarp.MORTTON_FLAGS) or flag)
    }

    private val history = listOf(
        READ_DIARY to "I read the diary that Herbi Flax left in Mort'ton.",
        MADE_SERUM to "I brewed the serum described in the diary.",
        HUNTING to "Razmire asked me to defeat five Loar Shades.",
        FIVE_SHADES to "I defeated five Loar Shades.",
        HELPED_RAZMIRE to "Razmire took two of the remains to examine.",
        HELPED_ULSQUIRE to "I took a sample to Ulsquire Shauncy.",
        LEARNED_ABOUT_TEMPLE to "Ulsquire told me about the old temple.",
        REPAIRING to "I helped repair the walls at Flamtaer.",
        CAN_LIGHT_ALTAR to "The temple was ready for the sacred flame.",
        BLESSED_OIL to "I sanctified olive oil in the flame.",
        MADE_PYRE_LOGS to "I treated logs with sacred oil.",
        LOADED_PYRE to "I set logs on a funeral pyre.",
        CREMATED to "I laid a shade to rest with a funeral rite."
    )

    private val hints = mapOf(
        UNSTARTED to "@dbl@Search the shelf in the ruined house in south-west Mort'ton.",
        READ_DIARY to "@dbl@Try making Serum 207 with tarromin, ashes and a vial of water.",
        MADE_SERUM to "@dbl@Try the serum on Razmire and ask him about the shadow creatures.",
        FIVE_SHADES to "@dbl@Take five Loar remains to Razmire.",
        HELPED_RAZMIRE to "@dbl@Use the serum on Ulsquire and show him one of the remains.",
        HELPED_ULSQUIRE to "@dbl@Ask Ulsquire about the ruined temple.",
        LEARNED_ABOUT_TEMPLE to "@dbl@Bring a hammer, planks, limestone bricks and swamp paste to Flamtaer.",
        REPAIRING to "@dbl@Help finish repairing the temple so that the altar can be lit.",
        CAN_LIGHT_ALTAR to "@dbl@Use olive oil on the sacred flame once you have built up Sanctity.",
        BLESSED_OIL to "@dbl@Use the sacred oil to prepare pyre logs.",
        MADE_PYRE_LOGS to "@dbl@Put the pyre logs on a funeral pyre.",
        LOADED_PYRE to "@dbl@Lay Loar remains on the logs and light the pyre.",
        CREMATED to "@dbl@Tell Ulsquire the funeral rite worked.",
        COMPLETE to "@red@QUEST COMPLETE!"
    )
}
