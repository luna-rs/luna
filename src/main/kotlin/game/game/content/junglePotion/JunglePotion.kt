/* Adapted from LostCityRS/Content at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.junglePotion

import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.content.druidicRitual.DruidicRitual
import game.obj.entrances.Entrances
import game.player.Jingles
import game.player.QuestJournalInterface
import game.skill.herblore.identifyHerb.Herb
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The five Jungle Potion finds, Trufitus's lessons and the revision-377 quest journal.
 *
 * @author lare96
 */
object JunglePotion {
    const val TRUFITUS = 740
    const val JOURNAL_BUTTON = 7365
    const val NOT_STARTED = 0
    const val ALL_HERBS_DELIVERED = 11
    const val COMPLETE = 12
    const val SPOKE_AFTER_COMPLETION = 13
    const val REWARD_XP = 775.0

    val trufitusPosition = Position(2809, 3086)
    private val progress = QuestProgress(PersistentVarp.JUNGLE_POTION, COMPLETE, 1, SPOKE_AFTER_COMPLETION)

    /**
     * The cache's native search objects and the order in which Trufitus requests their herbs.
     *
     * @author lare96
     */
    enum class Find(val herb: Herb, val title: String, val objectId: Int, val emptyId: Int?,
                    val searchText: String, val area: Position, val clue: List<String>) {
        SNAKE_WEED(Herb.SNAKE_WEED, "Snake Weed", 2575, 2576, "vine", Position(2776, 3033), listOf(
            "Look for vines to the south-west, where the ground turns soft and the water kisses your feet.")),
        ARDRIGAL(Herb.ARDRIGAL, "Ardrigal", 2577, 2578, "palm", Position(2870, 3115), listOf(
            "Ardrigal is related to the palm and grows in its shade.",
            "Follow the cliffs east until they meet the sand. Search the palms on the small peninsula.")),
        SITO_FOIL(Herb.SITO_FOIL, "Sito Foil", 2579, 2580, "scorched earth", Position(2784, 3067), listOf(
            "Sito Foil grows where the ground has been blackened by living flame.")),
        VOLENCIA_MOSS(Herb.VOLENCIA_MOSS, "Volencia Moss", 2581, 2582, "rock", Position(2850, 3035), listOf(
            "Volencia Moss clings to rocks and is hard to see.",
            "It favours rocks rich in metal. Try the mining site to the south-east of the village.")),
        ROGUES_PURSE(Herb.ROGUES_PURSE, "Rogue's Purse", 2583, null, "wall", Position(2831, 9500), listOf(
            "Rogue's Purse grows in caverns in the north of the island.",
            "Search the rocks along the northern cliffs for a hidden entrance. Take care down there, Bwana."));

        val assignedStage get() = 1 + ordinal * 2
        val foundStage get() = assignedStage + 1
    }

    fun stage(player: Player): Int = progress.stage(player)

    fun canStart(player: Player): Boolean = DruidicRitual.stage(player) == DruidicRitual.COMPLETE

    fun currentFind(stage: Int): Find? =
        if (stage in 1 until ALL_HERBS_DELIVERED) Find.entries[(stage - 1) / 2] else null

    internal fun start(player: Player): Boolean = canStart(player) && advance(player, 1)

    internal fun search(player: Player, obj: GameObject, find: Find) {
        player.sendMessage("You search the ${find.searchText}...")
        val item = find.herb.idItem
        val message = if (player.inventory.add(item)) {
            if (stage(player) == find.assignedStage) advance(player, find.foundStage)
            find.emptyId?.let { Entrances.replace(obj, it, 100) }
            "You find a herb."
        } else {
            "You find a herb, but you have no place to store it in your inventory."
        }
        player.newDialogue().give(item, message, false).open()
    }

    internal fun deliver(player: Player, find: Find): Boolean {
        if (stage(player) != find.foundStage || !player.inventory.remove(find.herb.identifiedItem)) return false
        return advance(player, find.foundStage + 1)
    }

    internal fun followUp(player: Player) {
        if (stage(player) == COMPLETE) advance(player, SPOKE_AFTER_COMPLETION)
    }

    private fun advance(player: Player, next: Int): Boolean {
        if (!progress.advance(player, next)) return false
        refresh(player)
        return true
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            in COMPLETE..SPOKE_AFTER_COMPLETION -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun finish(player: Player) {
        if (!progress.complete(player, ALL_HERBS_DELIVERED)) return
        player.skill(Skill.HERBLORE).let { it.experience += REWARD_XP }
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed the\\nJungle Potion Quest!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 220, Herb.MARRENTILL.identified))
                plr.sendText("${progress.questPoints} Quest Point", 12150)
                plr.sendText("775 Herblore XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun journal(player: Player) {
        val stage = stage(player)
        val journal = QuestJournalInterface("Jungle Potion")
        when {
            stage == NOT_STARTED -> {
                journal.addLine("@dbl@I can start by speaking to @dre@Trufitus Shakaya@dbl@ in the")
                journal.addLine("@dbl@main hut in @dre@Tai Bwo Wannai@dbl@ on @dre@Karamja@dbl@.")
                journal.newLine()
                val requirement = if (canStart(player)) "@str@" else "@dbl@"
                journal.addLine("${requirement}I must complete Druidic Ritual before I can help him.")
            }
            stage >= COMPLETE -> {
                journal.addLine("@str@I gathered five jungle herbs for Trufitus.")
                journal.addLine("@str@He brewed a potion and communed with the gods.")
                journal.addLine("@str@He taught me some Herblore techniques in return.")
                journal.newLine()
                journal.addLine("@red@QUEST COMPLETE!")
            }
            else -> {
                journal.addLine("@str@Trufitus asked me to gather herbs for his potion.")
                journal.newLine()
                Find.entries.filter { it.foundStage < stage }.forEach {
                    journal.addLine("@str@I gave Trufitus ${it.title}.")
                }
                if (stage == ALL_HERBS_DELIVERED) {
                    journal.newLine()
                    journal.addLine("@dbl@I should speak to @dre@Trufitus@dbl@ about the potion.")
                } else {
                    val find = checkNotNull(currentFind(stage))
                    val next = when {
                        stage == find.foundStage && player.inventory.contains(find.herb.identified) ->
                            "I need to give @dre@${find.title}@dbl@ to @dre@Trufitus@dbl@."
                        stage == find.foundStage && player.inventory.contains(find.herb.id) ->
                            "I need to identify the @dre@${find.title}@dbl@ before handing it in."
                        else -> "I need to pick fresh @dre@${find.title}@dbl@ for @dre@Trufitus@dbl@."
                    }
                    journal.newLine()
                    journal.addLine("@dbl@$next")
                }
            }
        }
        player.overlays.open(journal)
    }
}
