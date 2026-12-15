package game.content.christmasCrisis

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import game.player.book.BookInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * Tracks whether the player found and read Anti-Santa's private journal.
 *
 * @author lare96
 */
internal object BatteredJournal {
    const val ITEM = 7985

    private var Player.foundBatteredJournal by Attr.boolean().persist("christmas_battered_journal_found")
    private var Player.readBatteredJournal by Attr.boolean().persist("christmas_battered_journal_read")

    private val pages = listOf(
        listOf(
            """
            Santa's gone and lost it.
            He used to be fair. He
            knew who was really
            naughty and who was
            really nice. I believed
            in him once. Then came
            last Christmas.
            """.trimIndent(),
            """
            I'd been good all year.
            Ask anyone. Well, ask me.
            And what did I get for it?
            A keg of beer? The new
            RuneStation 5?
            """.trimIndent()
        ),
        listOf(
            """
            NOTHING. Not even a pair
            of leather boots, and I'd
            worn a hole through both
            soles by November.
            That's when I knew he
            was a fraud.
            """.trimIndent(),
            """
            I should be Santa. I've
            got a beard. I'm handsome.
            And if I were Santa,
            everyone would get a
            RuneStation 5 for
            Christmas.
            """.trimIndent()
        )
    )

    fun find(player: Player) {
        if (hasRead(player) || player.inventory.contains(ITEM) || player.bank.contains(ITEM)) {
            player.newDialogue().text("You don't find anything.").open()
            return
        }
        val journal = Item(ITEM)
        if (!player.inventory.add(journal)) {
            player.newDialogue().text("You find a journal, but your inventory is full.").open()
            return
        }
        player.foundBatteredJournal = true
        player.newDialogue().give(journal, "You find an old journal!", false).open()
    }

    fun read(player: Player) {
        if (!player.inventory.contains(ITEM)) return
        player.overlays.open(BookInterface("Battered journal", pages))
        if (player.foundBatteredJournal && player.overlays.has(BookInterface::class.java)) {
            player.readBatteredJournal = true
        }
    }

    fun hasRead(player: Player): Boolean = player.foundBatteredJournal && player.readBatteredJournal
}
