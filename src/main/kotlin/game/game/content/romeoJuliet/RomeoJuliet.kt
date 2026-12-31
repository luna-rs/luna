/*
 * Adapted from LostCityRS/Content scripts/quests/quest_romeojuliet and areas/area_varrock,
 * revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
 */
package game.content.romeoJuliet

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varbit
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter
import kotlin.random.Random

/**
 * Stores Romeo & Juliet's story stages and presents its journal and completion reward.
 *
 * @author lare96
 */
object RomeoJuliet {
    const val ROMEO = 639
    const val JULIET_SPAWN = 3323
    const val JULIET = 637
    const val FATHER_LAWRENCE = 640
    const val APOTHECARY = 638

    const val BERRIES = 753
    const val MESSAGE = 755
    const val POTION = 756
    const val JOURNAL_BUTTON = 7343

    const val NOT_STARTED = 0
    const val SPOKEN_ROMEO = 10
    const val SPOKEN_JULIET = 20
    const val PASSED_MESSAGE = 30
    const val SPOKEN_FATHER = 40
    const val SPOKEN_APOTHECARY = 50
    const val JULIET_CRYPT = 60
    const val COMPLETE = 100

    private const val JULIET_VISIBILITY = 1838
    private const val TITLE = "Romeo & Juliet"
    private val progress = QuestProgress(PersistentVarp.ROMEO_JULIET, COMPLETE, 5)

    fun stage(player: Player): Int = progress.stage(player)

    internal fun advance(player: Player, next: Int) {
        if (progress.advance(player, next)) refresh(player)
    }

    fun refresh(player: Player) {
        val stage = stage(player)
        player.sendVarbit(Varbit(JULIET_VISIBILITY, if (stage == JULIET_CRYPT) 1 else 0))
        val colour = when (stage) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun finish(player: Player) {
        if (!progress.complete(player, JULIET_CRYPT)) return
        refresh(player)
        player.playJingle(when (Random.nextInt(4)) {
            0 -> Jingles.QUEST_COMPLETE_3
            1 -> Jingles.QUEST_COMPLETE_2
            else -> Jingles.QUEST_COMPLETE_1
        })
        player.sendMessage("Congratulations! Quest complete!")
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nRomeo & Juliet Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, POTION))
                plr.sendText("${progress.questPoints} Quest Points", 12150)
                for (id in 12151..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val text = buildString {
            if (stage == NOT_STARTED) {
                append("@dbl@I can start this quest by talking to @dre@Romeo@dbl@ in @dre@Varrock|@dre@Square@dbl@.")
            } else if (stage == SPOKEN_ROMEO) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@dbl@I should go and speak to @dre@Juliet@dbl@. I can find her @dre@west@dbl@ of|@dre@Varrock@dbl@.")
            } else if (stage == SPOKEN_JULIET) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@dbl@I should take the @dre@message@dbl@ from @dre@Juliet@dbl@ to @dre@Romeo@dbl@ in @dre@Varrock|@dbl@central square.")
            } else if (stage == PASSED_MESSAGE) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@str@I delivered the message to Romeo, and he was sad to hear|@str@that Juliet's father opposed their marriage. However, he|")
                append("@str@said that Father Lawrence might be able to overcome this.|")
                append("@dbl@I should find @dre@Father Lawrence@dbl@ and see how we can help")
            } else if (stage == SPOKEN_FATHER) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@str@I delivered the message to Romeo, and he was sad to hear|@str@that Juliet's father opposed their marriage. However, he|")
                append("@str@said that Father Lawrence might be able to overcome this.|")
                append("@str@I found Father Lawrence and he suggested the use of a|@str@potion to fool Juliet's father that she is dead so that|")
                append("@str@Romeo and Juliet can be together in peace.|")
                append("@dbl@I need to find the @dre@Apothecary@dbl@ to make a @dre@cadava potion@dbl@.")
            } else if (stage == SPOKEN_APOTHECARY) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@str@I delivered the message to Romeo, and he was sad to hear|@str@that Juliet's father opposed their marriage. However, he|")
                append("@str@said that Father Lawrence might be able to overcome this.|")
                append("@str@I found Father Lawrence and he suggested the use of a|@str@potion to fool Juliet's father that she is dead so that|")
                append("@str@Romeo and Juliet can be together in peace.|")
                append("@str@I went to the Apothecary regarding making this cadava|@str@potion, and he told me to bring him some cadava berries.|")
                if (player.inventory.contains(POTION)) {
                    append("@dbl@I should take this @dre@cadava potion@dbl@ to @dre@Juliet@dbl@.")
                } else if (player.inventory.contains(BERRIES)) {
                    append("@dbl@I should take these @dre@cadava berries@dbl@ to the @dre@Apothecary@dbl@.")
                } else {
                    append("@dbl@I will have to find some @dre@cadava berries@dbl@.")
                }
            } else if (stage == JULIET_CRYPT) {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@str@I delivered the message to Romeo, and he was sad to hear|@str@that Juliet's father opposed their marriage. However, he|")
                append("@str@said that Father Lawrence might be able to overcome this.|")
                append("@str@I found Father Lawrence and he suggested the use of a|@str@potion to fool Juliet's father that she is dead so that|")
                append("@str@Romeo and Juliet can be together in peace.|")
                append("@str@I went to the Apothecary regarding making this cadava|@str@potion, and he told me to bring him some cadava berries.|")
                append("@str@After the Apothecary made me the potion, I delivered it to|@str@Juliet. She asked me to tell Romeo the plan.|")
                append("@dbl@I have to find @dre@Romeo@dbl@ and tell him what's happened.")
            } else {
                append("@str@I have agreed to find Juliet for Romeo and tell her how he|@str@feels. For some reason he can't just do this himself.|")
                append("@str@I found Juliet on the Western edge of Varrock, and told her|@str@about Romeo. She gave me a message to take back.|")
                append("@str@I delivered the message to Romeo, and he was sad to hear|@str@that Juliet's father opposed their marriage. However, he|")
                append("@str@said that Father Lawrence might be able to overcome this.|")
                append("@str@I found Father Lawrence and he suggested the use of a|@str@potion to fool Juliet's father that she is dead so that|")
                append("@str@Romeo and Juliet can be together in peace.|")
                append("@str@I went to the Apothecary regarding making this cadava|@str@potion, and he told me to bring him some cadava berries.|")
                append("@str@After the Apothecary made me the potion, I delivered it to|@str@Juliet. She asked me to tell Romeo the plan.|")
                append("@str@I told Romeo what was going to happen, but I'm not exactly|@str@sure he understood what was happening. Ah well, I was|")
                append("@str@rewarded for all of my help regardless.|")
                append("@red@QUEST COMPLETE!")
            }
        }
        val journal = QuestJournalInterface(TITLE)
        journal.addText(text)
        player.overlays.open(journal)
    }
}
