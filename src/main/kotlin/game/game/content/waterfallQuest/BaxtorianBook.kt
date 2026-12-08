package game.content.waterfallQuest

import game.player.book.BookInterface

/**
 * The two-page book found at the Baxtorian Falls tourist centre.
 *
 * @author lare96
 */
class BaxtorianBook : BookInterface("Book on Baxtorian", PAGES) {
    companion object {
        const val PREVIOUS = BookInterface.PREVIOUS
        const val NEXT = BookInterface.NEXT
        const val CLOSE = BookInterface.CLOSE

        private val PAGES = listOf(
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
}
