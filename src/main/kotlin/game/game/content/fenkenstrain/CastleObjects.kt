package game.content.fenkenstrain

import api.predef.*
import game.content.fenkenstrain.Fenkenstrain as Q
import game.content.priestInPeril.PriestInPeril
import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * Searches, excavations and repairs in the castle and its graveyards.
 *
 * @author lare96
 */
object CastleObjects {
    val west = Position(3542, 3558, 1)
    val east = Position(3555, 3558, 1)
    val graves = mapOf(Position(3502, 3576) to 4194, Position(3504, 3577) to 4195,
        Position(3506, 3576) to 4196, GardenerGuide.grave to Q.EMPTY_HEAD)
    private val epitaphs = mapOf(4194 to "Lady Rologayne", 4195 to "Lord Rolomir",
        4196 to "Lord Rolovan", Q.EMPTY_HEAD to "Ed Lestwit")

    fun read(p: Player, tile: Position) {
        p.sendMessage("Here lies ${epitaphs[graves[tile]] ?: "an unknown soul"}. Rest in peace.")
    }

    fun digNearby(p: Player): Boolean {
        if (Q.stage(p) != Q.PARTS) return false
        val tile = graves.keys.firstOrNull { p.position.isWithinDistance(it, 1) } ?: return false
        dig(p, tile)
        return true
    }

    fun dig(p: Player, tile: Position) {
        val item = graves[tile]
        when {
            Q.SPADE !in p.inventory -> p.sendMessage("You need a spade to dig here.")
            item == null || !Q.needs(p, if (item == Q.EMPTY_HEAD) Q.HEAD else item) ->
                p.sendMessage("You find only loose earth.")
            item == Q.EMPTY_HEAD && !Q.has(p, Q.GARDENER_MET) ->
                p.sendMessage("Perhaps the gardener could tell you who's buried here.")
            item == Q.EMPTY_HEAD && PriestInPeril.owns(p, Q.HEAD) -> p.sendMessage("You have the gardener's head.")
            else -> {
                p.animation(Animation(830))
                Q.collect(p, item)
            }
        }
    }

    fun book(p: Player, tile: Position) {
        when (tile) {
            west, east -> CastleDialogue.book(p, tile == east)
            else -> p.sendMessage("These books are covered in dust.")
        }
    }

    fun combine(p: Player, first: Int, second: Int, result: Int) {
        if (!p.isAlive || first !in p.inventory || second !in p.inventory) return
        when (result) {
            Q.STAR -> if (Q.stage(p) != Q.PARTS || Q.has(p, Q.MEMORIAL)) return
            Q.HEAD -> if (!Q.needs(p, Q.HEAD)) return
            in 4191..4193 -> {
                if (Q.stage(p) != Q.REPAIR) return
                if (!p.inventory.remove(Item(Q.WIRE))) return p.sendMessage("You need bronze wire to tie on the cane.")
            }
            else -> return
        }
        p.inventory.remove(Item(first))
        p.inventory.replace(second, result)
        p.sendMessage(when (result) {
            Q.STAR -> "The two pieces lock together to form a star amulet."
            Q.HEAD -> "The brain fits inside the gardener's head. It looks almost thoughtful."
            else -> "You bind the cane to the handle with bronze wire."
        })
    }

    fun cupboard(p: Player, obj: GameObject) {
        if (Q.stage(p) != Q.REPAIR || !Q.has(p, Q.SHED_OPEN)) return
        if (obj.id == 5156) Entrances.replace(obj, 5157, 10)
        else if ((4190..4193).none { PriestInPeril.owns(p, it) }) Q.collect(p, Q.BRUSH)
    }

    fun cane(p: Player) {
        if (Q.stage(p) != Q.REPAIR || !Q.has(p, Q.SHED_OPEN)) return
        val attached = (4191..4193).firstOrNull { PriestInPeril.owns(p, it) }?.minus(4190) ?: 0
        if (p.inventory.computeAmountForId(Q.CANE) + p.bank.computeAmountForId(Q.CANE) + attached < 3) {
            Q.give(p, Q.CANE, "You take a garden cane.")
        } else p.sendMessage("Three canes will reach the top of the chimney.")
    }

    fun sweep(p: Player, tile: Position) {
        when {
            Q.stage(p) != Q.REPAIR -> p.sendMessage("You stir up a cloud of soot.")
            tile != Position(3544, 3555, 1) -> p.sendMessage("There's nothing caught in this flue.")
            4193 !in p.inventory -> p.sendMessage("The brush won't reach. Try adding more canes.")
            !PriestInPeril.owns(p, Q.ROD) -> Q.collect(p, Q.MOULD)
        }
    }

    fun repair(p: Player) {
        when {
            Q.stage(p) != Q.REPAIR -> p.sendMessage("The conductor needs no attention from you just now.")
            p.crafting.level < 20 -> p.sendMessage("You need level 20 Crafting to repair it.")
            2347 !in p.inventory -> p.sendMessage("You need a hammer.")
            !p.inventory.remove(Item(Q.ROD)) -> p.sendMessage("You need a silver conductor.")
            else -> {
                Q.mark(p, Q.REPAIRED)
                Q.advance(p, Q.REPAIR)
                p.animation(Animation(898))
                p.sendMessage("Lightning strikes the conductor! A terrible cry rises from the laboratory below.")
            }
        }
    }
}
