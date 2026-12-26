package game.content.gardenOfTranquillity

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import io.luna.game.model.EntityState
import io.luna.game.model.Locatable
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import game.content.gardenOfTranquillity.Garden as Q

/**
 * Personal statue trolleys. Moving out of sight, inactivity and logout return an unplaced statue to its base.
 *
 * @author lare96
 */
object Statues {
    /**
 * Source, gate, Varrock arrival and final approach for a palace statue.
 *
 * @author lare96
 */
    enum class Route(val bit: Int, val source: Int, val plinth: Int, val actor: Int, val origin: Position,
                     val gate: Position, val arrival: Position, val destination: Position) {
        SARADOMIN(963, 9250, 9253, 2582, Position(2965, 3381), Position(2965, 3395),
            Position(3214, 3500), Position(3229, 3479)),
        KING(964, 9251, 9252, 2583, Position(3231, 3217), Position(3231, 3237),
            Position(3214, 3500), Position(3233, 3487));

        fun state(p: Player) = Q.value(p, bit)
        val stops = listOf(gate, arrival, Position(3225, 3500), Position(3225, 3492),
            Position(destination.x, 3492), destination)
    }

    /**
 * A private statue with a bounded lifetime and a route through the palace grounds.
 *
 * @author lare96
 */
    class Cart(val owner: Player, val route: Route, tile: Position) : Npc(owner.context, route.actor, tile) {
        var leg = 0
        var expires = System.currentTimeMillis() + 300_000L
        var nextMove = 0L

        init {
            respawnTicks = -1
        }

        override fun isViewableFrom(other: Locatable) = other === owner && super.isViewableFrom(other)
    }

    var Player.cart by Attr.nullableObj(Cart::class)
        private set

    fun clear(p: Player) {
        val cart = p.cart
        p.cart = null
        if (cart != null && cart.state == EntityState.ACTIVE) p.world.npcs.remove(cart)
        for (route in Route.entries) if (route.state(p) == 1) Q.set(p, route.bit, 0)
    }

    fun tick(p: Player) {
        val cart = p.cart ?: return
        if (cart.state != EntityState.ACTIVE || !p.isAlive || !p.position.isWithinDistance(cart.position, 16) ||
            System.currentTimeMillis() >= cart.expires) {
            clear(p)
            p.sendMessage("The guards have taken the abandoned statue back.")
        }
    }

    fun load(p: Player, route: Route) {
        if (Q.stage(p) != 40 || Q.TROLLEY !in p.inventory || route.state(p) != 0) return
        if (p.cart != null) {
            p.sendMessage("Finish moving the other statue first.")
            return
        }
        val cart = Cart(p, route, route.origin.translate(0, 2))
        if (!p.world.npcs.add(cart)) return
        p.cart = cart
        Q.set(p, route.bit, 1)
        if (route == Route.SARADOMIN && Q.value(p, 962) == 0) {
            p.newDialogue().npc(9, "Where's that statue gone? The captain will have our heads!")
                .npc(9, "We saw nothing. I was watching the gate and you were watching me.").open()
            Q.set(p, 962, 1)
        }
        p.sendMessage("Push the trolley north to the gate. A big push moves it four squares.")
    }

    fun inspect(p: Player, route: Route) {
        p.sendMessage(if (route.state(p) == 2) "The statue is secure." else "Bring the statue here and use Place on the trolley.")
    }

    fun push(p: Player, npc: Npc, option: Int) {
        val cart = p.cart ?: return
        if (npc !== cart || Q.stage(p) != 40 || cart.route.state(p) != 1 || !p.position.isWithinDistance(cart.position, 2)) return
        val now = System.currentTimeMillis()
        if (now < cart.nextMove) return
        val route = cart.route
        if (option == 4) {
            if (cart.position != route.destination) {
                p.sendMessage("Move the trolley beside its empty plinth first.")
                return
            }
            Q.set(p, route.bit, 2)
            clear(p)
            p.sendMessage("You ease the statue onto its plinth.")
            return
        }
        val target = route.stops[cart.leg]
        val from = cart.position
        val distance = if (option == 3) 4 else 1
        fun shift(delta: Int) = delta.coerceIn(-distance, distance) * if (option == 2) -1 else 1
        val next = from.translate(shift(target.x - from.x), shift(target.y - from.y))
        if (!next.isWithinDistance(target, 22) || next == from) return
        cart.nextMove = now + 1200L
        cart.expires = now + 300_000L
        p.animation(Animation(if (option == 2) 2576 else 2572))
        if (next == route.gate) {
            cart.move(route.arrival)
            p.move(route.arrival.translate(-1, 0))
            cart.leg = 2
            p.sendMessage("After a long journey you arrive north of Varrock Palace. Keep pushing towards the garden.")
        } else {
            cart.move(next)
            if (next == target && cart.leg < route.stops.lastIndex) cart.leg++
            if (next == route.destination) p.sendMessage("The statue is in position. Choose Place.")
        }
    }
}
