package game.content.monkeyMadness

import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.dialogue.DialogueUtils

/**
 * Opens a conversation written with [build].
 */
internal fun Player.talk(build: DialogueQueueBuilder.() -> Unit) = newDialogue().apply(build).openQueued()

/**
 * Runs [action] as the line before it comes up, so progress is kept by a player who reads no further.
 */
internal fun DialogueQueueBuilder.mark(action: (Player) -> Unit): DialogueQueueBuilder = onLastOpen(action)

/**
 * Shows [item] with [text] under it, without handing it over.
 */
internal fun DialogueQueueBuilder.box(item: Int, text: String): DialogueQueueBuilder = give(Item(item), text, false)

internal fun DialogueQueueBuilder.choose(vararg options: DialogueOption): DialogueQueueBuilder =
    options(options.toList())

internal fun option(text: String, action: (Player) -> Unit) = DialogueOption(text, action)

/**
 * Shared pieces of the quest's conversations.
 *
 * @author TheLining
 */
internal object MmTalk {
    private val noises = listOf("Ah Ah!" to 2, "Ah Uh Ah!" to 3, "Ah!" to 1, "Ook Ah Ook!" to 3, "Ook Ah Uh!" to 3,
        "Ook Ook!" to 2, "Ook!" to 1, "Ook." to 1)

    /**
     * At least eight words of monkey noise.
     */
    fun noise(): String {
        val words = ArrayList<String>()
        var count = 0
        while (count < 8) {
            val (noise, length) = noises.random()
            words += noise
            count += length
        }
        return words.joinToString(" ")
    }

    /**
     * What a monkey says to someone who lacks the amulet.
     */
    fun DialogueQueueBuilder.gibberish(npc: Int): DialogueQueueBuilder = npc(npc, *DialogueUtils.splitChatLines(noise()))

    /**
     * A monkey talking at a player who can't follow it.
     */
    fun lost(player: Player, npc: Int, pronoun: String = "he") = player.talk {
        gibberish(npc)
        text("You cannot understand what $pronoun is saying.")
    }

    fun near(player: Player, npc: Npc, distance: Int = 5) = player.isAlive && npc.state == EntityState.ACTIVE &&
        player.position.z == npc.position.z && player.position.isWithinDistance(npc.position, distance)

    /**
     * The nearest live [id] within [distance] of [player], or `null`.
     */
    fun find(player: Player, id: Int, distance: Int): Npc? =
        player.world.locator.findNpcs(player.position, distance) { it.id == id && it.isAlive }
            .minByOrNull { it.position.computeLongestDistance(player.position) }

    /**
     * Puts [id] in the pack, or at the player's feet when it is full.
     */
    fun hand(player: Player, id: Int, amount: Int = 1) {
        if (!player.inventory.add(Item(id, amount))) player.world.addItem(id, amount, player.position, player)
    }

    fun owns(player: Player, id: Int) = Mm.carries(player, id) || player.bank.contains(id)
}
