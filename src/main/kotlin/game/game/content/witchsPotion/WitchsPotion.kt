/* Adapted from LostCityRS/Content quest_hetty at 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50. */
package game.content.witchsPotion

import api.predef.ext.addItem
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import game.skill.cooking.cookFood.Cooking
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * Tracks Hetty's ingredients and the potion, and presents the original journal and reward.
 *
 * @author lare96
 */
object WitchsPotion {
    const val HETTY = 307
    const val CAULDRON = 2024
    const val JOURNAL = 7348
    const val EYE_OF_NEWT = 221
    const val RATS_TAIL = 300
    const val ONION = 1957
    const val BURNT_MEAT = Cooking.BURNT_MEAT
    const val STARTED = 1
    const val POTION_READY = 2
    const val COMPLETE = 3
    const val MAGIC_XP = 325.0
    const val DRINK_TEXT = "You drink from the cauldron."

    private const val TITLE = "Witch's Potion"
    val cauldron = Position(2967, 3205)
    val rats = setOf(47, 2682)

    private val ingredientNames = linkedMapOf(ONION to "an onion", RATS_TAIL to "a rat's tail",
        BURNT_MEAT to "a piece of burnt meat", EYE_OF_NEWT to "an eye of newt")
    val ingredients: Set<Int> get() = ingredientNames.keys
    private val offerings = ingredients.map { Item(it) }
    private val progress = QuestProgress(PersistentVarp.WITCHS_POTION, COMPLETE, 1)

    fun stage(player: Player) = progress.stage(player)

    fun hasIngredients(player: Player) = player.inventory.containsAll(offerings)

    fun start(player: Player): Boolean {
        if (!player.isAlive || !progress.advance(player, STARTED)) return false
        refresh(player)
        return true
    }

    fun handIn(player: Player): Boolean {
        if (!player.isAlive || stage(player) != STARTED || !hasIngredients(player) ||
            !progress.advance(player, POTION_READY)) return false
        player.inventory.removeAll(offerings)
        refresh(player)
        return true
    }

    fun dropTail(rat: Npc, killer: Player) {
        if (killer.isEventBot || stage(killer) !in STARTED..POTION_READY ||
            killer.inventory.contains(RATS_TAIL) || killer.bank.contains(RATS_TAIL)) return
        val view = ChunkUpdatableView.localView(killer)
        rat.world.addItem(DeathGroundItem(rat.context, RATS_TAIL, 1, rat.position, view, rat))
    }

    fun drink(player: Player) {
        if (stage(player) != POTION_READY) {
            player.newDialogue().player("I think I'll leave the potion alone for now.").open()
            return
        }
        player.newDialogue()
            .text("$DRINK_TEXT It tastes horrible, but you feel your magic grow stronger.")
            .then(::finish).open()
    }

    private fun finish(player: Player) {
        if (!player.isAlive || !progress.complete(player, POTION_READY)) return
        val magic = player.skill(Skill.MAGIC)
        magic.experience += MAGIC_XP
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nWitch's Potion!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 250, EYE_OF_NEWT))
                plr.sendText("${progress.questPoints} Quest Point", 12150)
                plr.sendText("325 Magic XP", 12151)
                for (id in 12152..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            COMPLETE -> 0x00ff00
            STARTED, POTION_READY -> 0xffff00
            else -> 0xff0000
        }
        player.queue(WidgetColourMessageWriter(JOURNAL, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface(TITLE)
        when (stage(player)) {
            0 -> {
                journal.addLine("@dbl@I can start this quest by talking to @dre@Hetty@dbl@ in her house")
                journal.addLine("@dbl@in @dre@Rimmington@dbl@.")
            }
            STARTED -> {
                journal.addLine("@str@Hetty offered to improve my magic with a potion.")
                journal.newLine()
                journal.addLine("@dbl@I need to bring Hetty the following ingredients:")
                for ((id, name) in ingredientNames) {
                    journal.addLine(if (player.inventory.contains(id)) "@str@I have $name." else "@dre@${name.replaceFirstChar { it.uppercaseChar() }}.")
                }
            }
            else -> {
                journal.addLine("@str@I brought Hetty an onion, a rat's tail, some burnt")
                journal.addLine("@str@meat and an eye of newt. She made a potion.")
                journal.newLine()
                if (stage(player) == POTION_READY) {
                    journal.addLine("@dbl@I should drink from Hetty's @dre@cauldron@dbl@.")
                } else {
                    journal.addLine("@str@I drank the potion and improved my magic.")
                    journal.newLine()
                    journal.addLine("@red@QUEST COMPLETE!")
                }
            }
        }
        player.overlays.open(journal)
    }
}
