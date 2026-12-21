package game.content.spiritTrees

import api.predef.*
import game.content.spiritTrees.SpiritTree.GNOME_STRONGHOLD
import game.content.spiritTrees.SpiritTree.TREE_GNOME_VILLAGE

object1(SpiritTrees.STRONGHOLD_TREE) {
    SpiritTrees.talkToOldTree(plr, GNOME_STRONGHOLD.destinations)
}

object1(SpiritTrees.VILLAGE_TREE) {
    SpiritTrees.talkToOldTree(plr, TREE_GNOME_VILLAGE.destinations)
}

object1(SpiritTrees.YOUNG_TREE) {
    SpiritTrees.talkToYoungTree(plr)
}
