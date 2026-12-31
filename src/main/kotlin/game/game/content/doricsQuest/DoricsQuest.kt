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
                plr.sendText("You have completed\\nDoric's Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, Pickaxe.STEEL.id))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("1,300 Mining XP", 12151)
                plr.sendText("180 Coins", 12152)
                plr.sendText("Use of Doric's Anvils", 12153)
                for (id in 12154..12155) plr.sendText("", id)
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
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by talking to @dre@Doric@dbl@ at his home|@dbl@north of @dre@Falador@dbl@.")
            } else if (stage == STARTED) {
                append("@str@I have spoken to @dre@Doric||")
                append("@dbl@I need to collect some items and bring them to @dre@Doric|")
                if (player.inventory.computeAmountForId(Ore.CLAY.item) >= 6) {
                    append("@str@6 Clay|")
                } else {
                    append("@dre@6 Clay|")
                }
                if (player.inventory.computeAmountForId(Ore.COPPER.item) >= 4) {
                    append("@str@4 Copper Ore|")
                } else {
                    append("@dre@4 Copper Ore|")
                }
                if (player.inventory.computeAmountForId(Ore.IRON.item) >= 2) {
                    append("@str@2 Iron Ore|")
                } else {
                    append("@dre@2 Iron Ore|")
                }
            } else {
                append("@str@I have spoken to @dre@Doric||@str@I have collected some Clay, Copper Ore, and Iron Ore.||@str@Doric rewarded me for all my hard work.|@str@I can now use Doric's Anvils whenever I want.|@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Dorics' Quest")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
