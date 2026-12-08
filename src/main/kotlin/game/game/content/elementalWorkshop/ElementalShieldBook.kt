package game.content.elementalWorkshop

import game.player.book.BookInterface

/**
 * The battered book's introduction and surviving account of the sealed workshop.
 *
 * @author lare96
 */
class ElementalShieldBook : BookInterface("Book of the elemental shield", listOf(
    listOf(
        "Introduction\n\nEarly in the Fifth Age, a new\nore was discovered near the\nvillage of the Seers. This ore\ncould absorb and focus the\nenergy of the elements.",
        "Artisans came to work the ore\nat a nearby workshop. There\nthey learned to shape the raw\nmetal into devices of great\npower."
    ),
    listOf(
        "The workshop\n\nIn time the artisans crafted\nweapons whose power worried\nthe magi. They sealed the\nworkshop and sought to erase\nthe old methods for good.",
        "This book survived their work.\nLook closely at the old leather\nbinding. You may still find a\nway into the workshop within\nthis very volume."
    )
))
