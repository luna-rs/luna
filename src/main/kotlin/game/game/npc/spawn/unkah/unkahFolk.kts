package game.npc.spawn.unkah

import api.predef.*
import game.npc.spawn.GeneralStore
import game.npc.spawn.Townsfolk
import game.npc.spawn.shantayPass.ShantayPass
import game.obj.crossings.CrossingRule
import io.luna.game.model.item.Item
import io.luna.util.parser.impl.ImportedNpcs

/*
 * The people of the ruined port of Unkah.
 *
 * TODO Tempoross and the rewards of the Spirit Anglers do not exist here.
 */
Townsfolk.talk(10606..10609,
    "The sea has moods. We only try to be there for the good ones.",
    "Cast, wait, listen. The third part is the one that people forget.",
    "They call this a ruin. The fish don't seem to mind.")
Townsfolk.talk(mapOf(
    10583 to "She'll sail again as soon as I find out which end of her is leaking.",
    10584 to "My brother has the bigger ship. I have the better hat.",
    10604 to "The captain says to swab the deck. The captain never says please.",
    10605 to "The spirits of the sea are restless. We calm them down, and they let us fish.",
    10612 to "Forty years at sea and not one night of good sleep. Now I have a bed that doesn't rock, and I can't sleep in it.",
    10613 to "These walls are older than Al Kharid. Somebody ought to write that down. I suppose that would be me.",
    10614 to "Hot day. It was hot yesterday, too. I'm seeing a pattern.",
    10615 to "If you find a red sandal, it's mine. The sea has the other one.",
    10616 to "I came here for the peace and quiet. Then the fishing got good.",
    10617 to "The desert ends right here. You can stand with one foot in the sand and the other in the sea."))

// The guards at the passes of Unkah sell what Shantay sells, and a single pass for its shop price.
val GUARD = ImportedNpcs.npc(10634)
npc1(GUARD) {
    plr.newDialogue().npc(GUARD, "It's a long walk through the desert, and you need a pass for it. I can sell you one, and water too.").open()
}
npc2(GUARD) { GeneralStore.open(plr, "Shantay Pass Shop") }
npc3(GUARD) {
    if (plr.inventory.hasSpaceFor(Item(ShantayPass.PASS)) && plr.inventory.remove(Item(995, CrossingRule.PASS_PRICE))) {
        plr.inventory.add(Item(ShantayPass.PASS))
        plr.sendMessage("You purchase a Shantay Pass.")
    } else {
        plr.sendMessage("You need ${CrossingRule.PASS_PRICE} coins and room in your pack to buy a pass.")
    }
}
