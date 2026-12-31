/* Adapted from LostCityRS/Content quest_gobdip at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.goblinDiplomacy

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.Messages
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Saves the generals' armour trials and presents the journal and completion reward.
 *
 * @author lare96
 */
object GoblinDiplomacy {
    const val BENTNOZE = 296
    const val WARTFACE = 297
    const val BARTENDER = 734
    const val JOURNAL_BUTTON = 7338
    const val GOLD_BAR = 2357
    const val CRAFTING_XP = 200.0
    const val STARTED = 1
    const val NEED_ORANGE = 2
    const val NEED_BLUE = 3
    const val NEED_BROWN = 4
    const val GAVE_BROWN = 5
    const val COMPLETE = 6

    const val ASK_RUMOUR = "Not very busy in here today, is it?"
    val offerToInvestigate = listOf("Well, if I have time, I'll see if I can go and knock some", "sense into them.")

    private val progress = QuestProgress(PersistentVarp.GOBLIN_DIPLOMACY, COMPLETE, 5)

    fun stage(player: Player): Int = progress.stage(player)

    fun start(player: Player) {
        if (player.isAlive && progress.advance(player, STARTED)) refresh(player)
    }

    internal fun promiseArmour(player: Player) {
        if (player.isAlive && stage(player) == STARTED) progress.advance(player, NEED_ORANGE)
    }

    internal fun handIn(player: Player, expectedStage: Int, armour: Int): Boolean {
        if (!player.isAlive || stage(player) != expectedStage || !player.inventory.remove(armour)) return false
        return progress.advance(player, expectedStage + 1)
    }

    internal fun finish(player: Player) {
        if (!player.isAlive || stage(player) != GAVE_BROWN) return
        val reward = Item(GOLD_BAR)
        if (!player.inventory.hasSpaceFor(reward)) {
            player.sendMessage(Messages.inventoryFull())
            return
        }
        if (!progress.complete(player, GAVE_BROWN)) return

        check(player.inventory.add(reward))
        player.skill(Skill.CRAFTING).let { it.experience += CRAFTING_XP }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nGoblin Diplomacy Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, GOLD_BAR))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                plr.sendText("200 Crafting XP", 12151)
                plr.sendText("A Gold Bar", 12152)
                for (id in 12153..12155) plr.sendText("", id)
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
        val stage = stage(player)
        val text = buildString {
            if (stage == 0) {
                append("@dbl@I can start this quest by talking to the @dre@Bartender@dbl@ in|@dre@Port Sarim@dbl@.")
            } else if (stage == STARTED) {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@dbl@I should @dre@investigate@dbl@ before it turns into a full blown war.")
            } else if (stage == NEED_ORANGE) {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@str@I spoke to Generals Wartface and Bentnoze in the Goblin|@str@Village and found that the goblins were on the brink of civil|")
                append("@str@war over the colour of their armour. I offered to help the|@str@generals by finding another colour that they both like.||")
                append("@dbl@I should bring the goblins some @dre@Orange Goblin Armour@dbl@.")
            } else if (stage == NEED_BLUE) {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@str@I spoke to Generals Wartface and Bentnoze in the Goblin|@str@Village and found that the goblins were on the brink of civil|")
                append("@str@war over the colour of their armour. I offered to help the|@str@generals by finding another colour that they both like.|")
                append("@str@I gave some Orange Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.||")
                append("@dbl@They asked me to bring them some @dre@Blue Goblin Armour@dbl@|@dbl@to try out instead.")
            } else if (stage == NEED_BROWN) {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@str@I spoke to Generals Wartface and Bentnoze in the Goblin|@str@Village and found that the goblins were on the brink of civil|")
                append("@str@war over the colour of their armour. I offered to help the|@str@generals by finding another colour that they both like.|")
                append("@str@I gave some Orange Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.|")
                append("@str@They asked me to bring them some Blue Goblin Armour to|@str@try out instead.|")
                append("@str@I gave some Blue Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.||")
                append("@dbl@They asked me to bring them some of their original @dre@Brown|@dre@Goblin Armour@dbl@ to try out instead.")
            } else if (stage == GAVE_BROWN) {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@str@I spoke to Generals Wartface and Bentnoze in the Goblin|@str@Village and found that the goblins were on the brink of civil|")
                append("@str@war over the colour of their armour. I offered to help the|@str@generals by finding another colour that they both like.|")
                append("@str@I gave some Orange Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.|")
                append("@str@They asked me to bring them some Blue Goblin Armour to|@str@try out instead.|")
                append("@str@I gave some Blue Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.|")
                append("@str@They asked me to bring them some of their original Brown|@str@Goblin Armour to try out instead.|")
                append("@str@I gave General Wartface and General Bentnoze some of|@str@their original Brown Goblin Armour.||")
                append("@dbl@I should see if they liked the @dre@Brown Goblin Armour@dbl@.")
            } else {
                append("@str@I spoke to the bartender in Port Sarim who heard a|@str@rumour that the goblins up by the mountain are arguing|@str@about the colour of their armour.|")
                append("@str@I spoke to Generals Wartface and Bentnoze in the Goblin|@str@Village and found that the goblins were on the brink of civil|")
                append("@str@war over the colour of their armour. I offered to help the|@str@generals by finding another colour that they both like.|")
                append("@str@I gave some Orange Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.|")
                append("@str@They asked me to bring them some Blue Goblin Armour to|@str@try out instead.|")
                append("@str@I gave some Blue Goblin Armour to General Wartface|@str@and General Bentnoze, but they didn't like it.|")
                append("@str@They asked me to bring them some of their original Brown|@str@Goblin Armour to try out instead.|")
                append("@str@I gave General Wartface and General Bentnoze some of|@str@their original Brown Goblin Armour, and it turned out to be|")
                append("@str@their favourite. They're clearly not the smartest, but that's|@str@goblins for you.||")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("Goblin Diplomacy")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
