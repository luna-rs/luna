package game.content.rovingElves

import api.predef.ext.addItem
import api.predef.ext.addObject
import api.predef.ext.animation
import api.predef.ext.playJingle
import api.predef.ext.removeObject
import api.predef.ext.scheduleOnce
import api.predef.strength
import api.quest.QuestProgress
import game.content.quests.Quest
import game.content.waterfallQuest.WaterfallQuest
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.ObjectDirection
import io.luna.game.model.`object`.ObjectType
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Glarial's consecration seed, the burial ritual and Islwyn's reward.
 *
 * @author lare96
 */
object RovingElves {
    const val JOURNAL = 12139
    const val GUARDIAN = 1681
    const val SEED = 4205
    const val ENCHANTED = 4206
    const val BOW = 4222
    const val SHIELD = 4233
    const val SPADE = 952

    const val ACCEPTED = 1
    const val HUNT = 2
    const val PLANTED = 5
    const val COMPLETE = 6
    private val progress = QuestProgress(PersistentVarp.ROVING_ELVES, COMPLETE, 1)

    fun stage(player: Player) = progress.stage(player)

    fun canStart(player: Player) = WaterfallQuest.stage(player) == WaterfallQuest.COMPLETE &&
        Quest.REGICIDE.completed(player)

    fun advance(player: Player, expected: Int, next: Int) {
        if (stage(player) == expected && progress.advance(player, next)) refresh(player)
    }

    fun owns(player: Player, id: Int) = player.inventory.contains(id) || player.bank.contains(id)

    fun dropSeed(giant: Npc, killer: Player) {
        if (giant.id != GUARDIAN || killer.isEventBot || stage(killer) != HUNT ||
            owns(killer, SEED) || owns(killer, ENCHANTED)) return
        val view = ChunkUpdatableView.localView(killer)
        giant.world.addItem(DeathGroundItem(giant.context, SEED, 1, giant.position, view, giant))
        killer.sendMessage("A grey consecration seed falls from the moss giant.")
    }

    private fun canPlant(player: Player, slot: Int): Boolean =
        player.isAlive && stage(player) == HUNT && player.inventory.contains(slot, ENCHANTED) &&
            player.position.isWithinDistance(WaterfallQuest.raisedChalice, 3)

    fun plant(player: Player, slot: Int) {
        if (player.isLocked || !player.inventory.contains(slot, ENCHANTED)) return
        if (!canPlant(player, slot)) {
            player.sendMessage("The seed belongs beside Glarial's ashes under Baxtorian Falls.")
            return
        }
        if (!player.inventory.contains(SPADE)) {
            player.sendMessage("You need a spade to plant the seed.")
            return
        }
        Entrances.sequence(player, {
            player.animation(Animation(830))
            player.sendMessage("You dig a small hole beside the chalice.")
        }, null, null, {
            player.animation(Animation(827))
        }, null, null, {
            if (canPlant(player, slot) && player.inventory.contains(SPADE) &&
                player.inventory.remove(slot, Item(ENCHANTED))) {
                advance(player, HUNT, PLANTED)
                player.sendMessage("Crystal branches unfurl, then fade away. The chamber falls silent.")
                val world = player.world
                val growth = GameObject.createDynamic(player.context, 5248, player.position, ObjectType.DEFAULT,
                    ObjectDirection.WEST, ChunkUpdatableView.localView(player))
                if (world.addObject(growth)) world.scheduleOnce(6) { world.removeObject(growth) }
            }
        })
    }

    fun finish(player: Player, reward: Int) {
        if (!player.isAlive || stage(player) != PLANTED || reward !in listOf(BOW, SHIELD)) return
        if (!player.inventory.hasSpaceFor(Item(reward))) {
            player.sendMessage("Make space for your reward and speak to Islwyn again.")
            return
        }
        if (!progress.complete(player, PLANTED)) return
        player.inventory.add(Item(reward))
        player.strength.experience += 10_000.0
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nRoving Elves quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, reward))
                val lines = listOf("1 Quest Point", "10,000 Strength XP",
                    if (reward == BOW) "Crystal bow (2/10)" else "Crystal shield (2/10)", "", "", "")
                lines.forEachIndexed { index, line -> plr.sendText(line, 12150 + index) }
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("Roving Elves")
        val current = stage(player)
        if (current == 0) {
            journal.addLine("@dbl@I can start by speaking to @dre@Islwyn@dbl@ in Isafdar.")
            journal.addLine("@dbl@He travels with Eluned west of Lletya.")
            journal.newLine()
            if (WaterfallQuest.stage(player) != WaterfallQuest.COMPLETE) {
                journal.addLine("@dre@I need to finish Waterfall Quest.")
            }
            if (!Quest.REGICIDE.completed(player)) journal.addLine("@dre@I need to finish Regicide.")
            journal.addLine("@dbl@I must defeat a level 84 moss giant unarmed.")
        } else {
            journal.addLine("@str@I told Islwyn I moved his grandmother's ashes.")
            if (current == ACCEPTED) journal.addLine("@dbl@I should ask Eluned about the burial rites.")
            if (current >= HUNT) journal.addLine("@str@Eluned explained how to protect Glarial's grave.")
            if (current == HUNT) journal.addLine("@dbl@" + when {
                player.inventory.contains(ENCHANTED) -> "I need a spade to plant the seed by the chalice\nunder Baxtorian Falls."
                player.bank.contains(ENCHANTED) -> "I left the enchanted seed in my bank."
                player.inventory.contains(SEED) -> "I must take the grey seed to Eluned in Isafdar."
                player.bank.contains(SEED) -> "I should fetch the grey seed from my bank for Eluned."
                else -> "I need the guardian's seed from Glarial's tomb.\nI must leave my combat equipment and runes behind."
            })
            if (current >= PLANTED) journal.addLine("@str@I planted the seed near Glarial's ashes.")
            if (current == PLANTED) journal.addLine("@dbl@I should tell Islwyn that Glarial is at peace.")
            if (current == COMPLETE) journal.addLine("@red@QUEST COMPLETE!")
        }
        player.overlays.open(journal)
    }
}
