package game.content.cooksAssistant

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.flourMill.FlourMill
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
 * Saved progress, journal and rewards for the Lumbridge Cook's quest.
 *
 * @author lare96
 */
object CooksAssistant {
    const val COOK = 278
    const val JOURNAL_BUTTON = 7333
    const val COOK_ANAGRAM = 2843
    const val MILK = 1927
    const val EGG = 1944
    const val FLOUR = FlourMill.POT_OF_FLOUR

    const val NOT_STARTED = 0
    const val STARTED = 1
    const val COMPLETE = 2
    private const val COOKING_XP = 300
    private const val CAKE = 1891

    private val progress = QuestProgress(PersistentVarp.COOKS_ASSISTANT, COMPLETE, 1)
    private val handIn = listOf(Item(MILK), Item(EGG), Item(FLOUR))

    fun stage(player: Player) = progress.stage(player)

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            STARTED -> 0xffff00
            else -> 0x00ff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun start(player: Player) {
        if (progress.advance(player, STARTED)) refresh(player)
    }

    internal fun hasIngredients(player: Player) = player.inventory.containsAll(handIn)

    internal fun finish(player: Player) {
        if (!hasIngredients(player)) {
            player.sendMessage("You need to have all three ingredients with you.")
            return
        }
        if (!progress.complete(player, STARTED)) return
        player.inventory.removeAll(handIn)
        player.skill(Skill.COOKING).let { it.experience += COOKING_XP }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the Cook's Assistant Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, CAKE))
                plr.sendText("${progress.questPoints} Quest Point", 12150)
                plr.sendText("$COOKING_XP Cooking XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by speaking to the @dre@Cook@dbl@ in the|@dre@Kitchen@dbl@ on the ground floor of @dre@Lumbridge Castle@dbl@.")
            } else if (stage == STARTED) {
                append("@dbl@It's the @dre@Duke of Lumbridges'@dbl@ birthday and I have to help @dbl@his @dre@Cook@dbl@ make him a birthday cake. To do this I need to @dbl@bring him the following ingredients:|")
                if (player.inventory.contains(MILK)) {
                    append("@str@I have a bucket of milk with me|")
                } else {
                    append("@dbl@a @dre@bucket@dbl@ of @dre@milk|")
                }
                if (player.inventory.contains(EGG)) {
                    append("@str@I have an egg with me|")
                } else {
                    append("@dbl@an @dre@egg|")
                }
                if (player.inventory.contains(FLOUR)) {
                    append("@str@I have a pot of flour with me")
                } else {
                    append("@dbl@a @dre@pot@dbl@ of @dre@flour|")
                }
            } else {
                append("@str@It was the Duke of Lumbridge's birthday, but his cook had @str@forgotten to buy the ingredients he needed to make him a @str@cake. I brought the cook an egg, some flour and some milk @str@and the cook made a delicious looking cake with them.||@str@As a reward he now lets me use his high quality range which|@str@lets me burn things less whenever I wish to cook there.|@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface("The Cook's Quest")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
