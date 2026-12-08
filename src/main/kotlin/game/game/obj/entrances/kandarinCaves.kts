package game.obj.entrances

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.plagueCity.PlagueCity as Quest
import game.content.plagueCity.PlagueCityDialogue
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.varp.Varbit

/**
 * The bucket of water and spade used to dig through the mud patch into the West Ardougne sewer.
 */
val BUCKET_OF_WATER = 1929
val BUCKET = 1925
val SPADE = 952

/**
 * Digging with a spade.
 */
val DIG = Animation(830)

/**
 * The varbit that shows the dug hole in the mud patch.
 */
val DUG_HOLE_VARBIT = 1785

/**
 * How many buckets of water the player has poured on the mud patch, and whether they've dug through it.
 */
var Player.mudPatchWater by Attr.int().persist("mud_patch_water")
var Player.mudPatchDug by Attr.boolean().persist("mud_patch_dug")

/**
 * Digs [plr] through the softened mud patch into the sewer.
 */
fun digThroughMud(plr: Player) {
    plr.animation(DIG)
    plr.newDialogue()
        .text("You dig deep into the soft soil... Suddenly it crumbles away!")
        .then {
            it.mudPatchDug = true
            it.sendVarbit(Varbit(DUG_HOLE_VARBIT, 1))
            val withEdmond = Quest.advance(it, Quest.SOFTENED, Quest.DUG)
            if (withEdmond) Quest.refreshScene(it)
            it.move(Quest.mudLanding)
            it.newDialogue().text("You fall through...", "...you land in the sewer.").open()
        }
        .open()
}

// The public mud-patch passage keeps its existing saved water and dug-hole state.
for (id in listOf(Quest.EDMOND_GARDEN, Quest.EDMOND_SEWER)) {
    npc1(id) { PlagueCityDialogue.edmond(plr, targetNpc, plr.mudPatchWater) }
}
for (patch in listOf(2531, 2532)) {
    useItem(BUCKET_OF_WATER).onObject(patch) {
        if (plr.mudPatchWater >= 4) {
            plr.newDialogue().text("You don't need to pour any more water. The soil is soft enough",
                                   "already.").open()
            return@onObject
        }
        if (plr.inventory.remove(usedItemIndex, Item(BUCKET_OF_WATER))) {
            plr.inventory.add(Item(BUCKET))
            plr.mudPatchWater++
            val stage = Quest.stage(plr)
            if (stage in Quest.SOFTENING until Quest.SOFTENED) Quest.advance(plr, stage, stage + 1)
            plr.newDialogue()
                .text("You pour water onto the soil.", if (plr.mudPatchWater == 4)
                    "The soil is now soft enough to dig into." else "The soil softens slightly.")
                .open()
        }
    }
    useItem(SPADE).onObject(patch) {
        if (plr.mudPatchWater < 4) {
            plr.newDialogue().text("You dig the soil...", "The ground is rather hard.").open()
        } else {
            digThroughMud(plr)
        }
    }
}

// The dug hole back down into the sewer.
object1(2532) {
    if (plr.mudPatchDug) {
        if (Quest.advance(plr, Quest.SOFTENED, Quest.DUG)) Quest.refreshScene(plr)
        plr.sendMessage("You climb down into the hole.")
        plr.move(Quest.mudLanding)
    }
}

on(LoginEvent::class) {
    plr.mudPatchWater
    if (plr.mudPatchDug) {
        plr.sendVarbit(Varbit(DUG_HOLE_VARBIT, 1))
    }
}
