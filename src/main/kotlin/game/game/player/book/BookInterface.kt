package game.player.book

import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetVisibilityMessageWriter

/**
 * The revision-377 book overlay. Each spread has a left and a right page.
 *
 * @author lare96
 */
open class BookInterface(private val title: String, private val spreads: List<List<String>>) : StandardInterface(837) {

    companion object {
        const val PREVIOUS = 839
        const val NEXT = 841
        const val CLOSE = 10162
    }

    private var page = 0

    override fun onOpen(plr: Player) = render(plr)

    fun turn(player: Player, offset: Int) {
        page = (page + offset).coerceIn(spreads.indices)
        render(player)
    }

    /**
     * Lets a book react when its reader reaches a particular spread.
     */
    protected open fun onPageRendered(player: Player, page: Int) = Unit

    private fun render(player: Player) {
        player.sendText(title, 903)
        for ((side, text) in spreads[page].withIndex()) {
            val lines = text.lines()
            for (index in 0..10) player.sendText(lines.getOrNull(index) ?: "", 843 + side * 11 + index)
        }
        player.sendText("", 14165)
        player.sendText("", 14166)
        player.queue(WidgetVisibilityMessageWriter(840, page == 0))
        player.queue(WidgetVisibilityMessageWriter(842, page == spreads.lastIndex))
        onPageRendered(player, page)
    }
}
