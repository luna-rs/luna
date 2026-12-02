package game.content.waterfallQuest

import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetVisibilityMessageWriter

/**
 * The native two-page book widget used by the tourist centre's Book on Baxtorian.
 *
 * @author lare96
 */
class BaxtorianBook : StandardInterface(837) {
    companion object {
        const val PREVIOUS = 839
        const val NEXT = 841
        const val CLOSE = 10162

        private val spreads = listOf(
            listOf(
                "The missing relics\n\nMany artefacts of elven history\nwere lost after the fourth age.\nThe greatest loss was the\nhidden treasure of Baxtorian.\n\nSome believe it lies unclaimed.\nOthers say dwarven miners\nfound it in the third age.",
                "Another great loss was Glarial's\npebble, a key that let her family\nvisit her tomb. A gnome family\ntook the pebble over a century\nago.\n\nTheir descendant Golrie is\nbelieved to have the stone in the\ncaves under the Tree Gnome\nVillage."
            ),
            listOf(
                "The sonnet of Baxtorian\n\nThe love between Baxtorian and\nGlarial was said to have lasted\nover a century. They lived in\npeace, learning and teaching\nthe laws of nature.\n\nWhen dark forces invaded his\nkingdom, Baxtorian left on a\nfive-year campaign.",
                "He returned to find his people\nslaughtered and his wife taken.\nAfter years of searching, he\nreturned to their home under\nBaxtorian Falls. He never came\nout again.\n\nOnly Glarial could follow him in.\nThe powers of nature still seem\nto protect him."
            ),
            listOf(
                "The power of nature\n\nBaxtorian and Glarial were\nmasters of nature. Trees grew,\nhills formed and rivers flooded\nat their command.\n\nBaxtorian perfected rune lore.\nHe could use the stones to\ncontrol water, earth and air.",
                "Ode to eternity\n\nA short piece written by\nBaxtorian himself.\n\nWhat care I for this mortal coil,\nWhere treasures are yet so frail,\nFor it is you that is my life blood,\nThe wine to my holy grail."
            )
        )
    }

    private var page = 0

    override fun onOpen(plr: Player) = render(plr)

    fun turn(player: Player, offset: Int) {
        page = (page + offset).coerceIn(spreads.indices)
        render(player)
    }

    private fun render(player: Player) {
        player.sendText("Book on Baxtorian", 903)
        for ((side, text) in spreads[page].withIndex()) {
            val lines = text.lines()
            for (index in 0..10) player.sendText(lines.getOrNull(index) ?: "", 843 + side * 11 + index)
        }
        player.sendText("", 14165)
        player.sendText("", 14166)
        player.queue(WidgetVisibilityMessageWriter(840, page == 0))
        player.queue(WidgetVisibilityMessageWriter(842, page == spreads.lastIndex))
    }
}
