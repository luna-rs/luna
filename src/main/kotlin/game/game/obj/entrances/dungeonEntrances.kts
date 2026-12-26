package game.obj.entrances

import api.predef.*
import api.predef.ext.*
import game.content.dwarfCannon.DwarfCannon
import game.content.natureSpirit.NatureSpiritScene
import game.content.undergroundPass.PassQuestScenes
import game.obj.doors.QuestDoors

/**
 * A rope.
 */
val ROPE = 954

/**
 * How many ticks a rope stays tied to a Kalphite Lair tunnel entrance.
 */
val ROPE_TICKS = 200

/**
 * The tunnel entrance into the Kalphite Lair, and the same entrance with a rope tied to it.
 */
val KALPHITE_LAIR = 3827
val KALPHITE_LAIR_TIED = 3828

/**
 * The tunnel entrance into the Kalphite Queen's chamber, and the same entrance with a rope tied to it.
 */
val KALPHITE_QUEEN = 3830
val KALPHITE_QUEEN_TIED = 3831

/**
 * The danger signs outside the Fremennik Slayer Dungeon and the Slayer Tower.
 */
val DANGER_SIGN = 5127

for (id in Entrance.BY_ID.keys) {
    if (id == Entrance.PLAGUE_CITY_PIPE.id) continue
    object1(id) {
        val entrance = Entrance.forObject(id, gameObject.position)
        if (entrance == null) {
            if (id == Entrance.SHADE_CATACOMBS_OUT.id) {
                QuestDoors.crossBronzeShadeDoor(plr, gameObject)
            } else {
                plr.sendMessage("Nothing interesting happens.")
            }
        } else if (!game.content.desertTreasure.DesertTreasure.allow(plr, entrance)) {
            return@object1
        } else if (entrance == Entrance.UNDERGROUND_PASS_SKULL_DOOR_LEFT ||
                   entrance == Entrance.UNDERGROUND_PASS_SKULL_DOOR_RIGHT) {
            PassQuestScenes.useSkullDoor(plr, entrance)
        } else if (entrance == Entrance.UNDERGROUND_PASS_TEMPLE_LEFT ||
                   entrance == Entrance.UNDERGROUND_PASS_TEMPLE_RIGHT) {
            PassQuestScenes.useTempleDoor(plr, gameObject, entrance)
        } else if (entrance == Entrance.LOST_TRIBE_TUNNEL) {
            game.content.lostTribe.TribeCaves.swamp(plr)
        } else if (entrance == Entrance.DWARF_CANNON_CAVE_IN) {
            Entrances.use(plr, entrance, DwarfCannon::enterCave)
        } else if (entrance == Entrance.FENKENSTRAIN_CAVE_GATE) {
            if (game.content.fenkenstrain.Fenkenstrain.unlock(plr, id)) Entrances.use(plr, entrance)
        } else if (entrance == Entrance.GROTTO_IN) {
            NatureSpiritScene.enter(plr)
        } else {
            Entrances.use(plr, entrance)
        }
    }
}

// The Kalphite Lair's tunnel entrances, which a rope has to be tied to before they can be climbed down. The rope is
// used up and stays tied for a while.
for ((entrance, tied) in listOf(KALPHITE_LAIR to KALPHITE_LAIR_TIED, KALPHITE_QUEEN to KALPHITE_QUEEN_TIED)) {
    useItem(ROPE).onObject(entrance) {
        if (plr.inventory[usedItemIndex]?.id == ROPE && Entrances.replace(gameObject, tied, ROPE_TICKS)) {
            plr.inventory.set(usedItemIndex, null)
        }
    }
    useItem(ROPE).onObject(tied) { plr.sendMessage("There's already a rope attached to this entrance.") }
}

// The Slayer areas' danger signs.
object1(DANGER_SIGN) {
    plr.newDialogue()
        .text("@red@WARNING!", "This area contains very dangerous creatures!", "Do not pass unless properly prepared!")
        .open()
}
