package game.content.doricsQuest

import api.predef.ext.playJingle
import api.predef.mining
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks Doric's request for materials and presents the journal and reward.
 *
 * @author lare96
 */
object DoricsQuest {
    const val DORIC = 284
    const val JOURNAL_BUTTON = 7336
    const val NOT_STARTED = 0
    const val STARTED = 10
    const val COMPLETE = 100
    private const val TITLE = "Doric's Quest"
    private const val MINING_XP = 1300.0
    private val coins = Item(Currency.COINS.id, 180)
    private val progress = QuestProgress(PersistentVarp.DORICS_QUEST, COMPLETE, 1)
    val materials = mapOf(Ore.CLAY to 6, Ore.COPPER to 4, Ore.IRON to 2)
    private val delivery = materials.map { (ore, amount) -> Item(ore.item, amount) }

    fun stage(player: Player): Int = progress.stage(player)

    internal fun start(player: Player) {
        if (progress.advance(player, STARTED)) refresh(player)
    }

    internal fun hasMaterials(player: Player): Boolean =
        delivery.all { player.inventory.computeAmountForId(it.id) >= it.amount }

    internal fun finish(player: Player) {
        if (!player.isAlive || stage(player) != STARTED || !hasMaterials(player)) return
        if (player.inventory.computeAmountForId(coins.id) > Int.MAX_VALUE - coins.amount) {
            player.sendMessage("You need room in your coin stack before Doric can pay you.")
            return
        }
        // Removing the unstackable materials frees room even when the inventory was full.
        if (!progress.complete(player, STARTED)) return
        player.inventory.updateAll(listOf(coins), delivery)
        player.mining.let { it.experience += MINING_XP }
        player.sendMessage("You hand the clay, copper ore and iron ore to Doric.")
        player.sendMessage("Doric hands you 180 coins.")
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\n$TITLE!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, Pickaxe.STEEL.id))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,300 Mining XP", 12151)
                plr.sendText("180 coins", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        when (stage(player)) {
            NOT_STARTED -> {
                journal.addLine("@dbl@I can start this quest by talking to @dre@Doric@dbl@ at his home")
                journal.addLine("@dbl@north of @dre@Falador@dbl@.")
            }
            COMPLETE -> {
                journal.addLine("@str@I spoke to Doric\nand brought him clay, copper ore and iron ore.")
                journal.addLine("@str@Doric rewarded me for my work.")
                journal.newLine()
                journal.addLine("@dre@QUEST COMPLETE!")
            }
            else -> {
                journal.addLine("@str@I have spoken to Doric.")
                journal.newLine()
                journal.addLine("@dbl@I need to collect these materials for @dre@Doric@dbl@:")
                for (item in delivery) {
                    val colour = if (player.inventory.computeAmountForId(item.id) >= item.amount) "@str@" else "@dre@"
                    journal.addLine("$colour${item.amount} ${item.itemDef.name}")
                }
            }
        }
        player.overlays.open(journal)
    }
}
