package api.bot.webwalk.walk.crossing

import api.bot.webwalk.plan.PlanLeg
import api.bot.webwalk.walk.LegContext
import game.content.waterbirth.Jarvald
import kotlin.time.Duration.Companion.seconds

/**
 * Uses Jarvald's native travel option and verifies the shore landing.
 *
 * @author lare96
 */
object JarvaldCrossing : CrossingHandler {
    const val ID = "jarvald"
    const val PAYMENT = "jarvald_fare"
    override suspend fun cross(context: LegContext, leg: PlanLeg): String? {
        val route = Jarvald.Route.entries.firstOrNull { leg.to.isWithinDistance(it.destination, 3) }
            ?: return "unknown Jarvald destination ${leg.to}"
        if (context.arrived(leg, 1)) return null
        if (Jarvald.fare(context.bot) > context.bot.inventory.computeAmountForId(995)) return "not enough coins for Jarvald"
        context.walk(leg.from, 0)?.let { return it }
        val npc = context.findNpc(route.departure, route.crew, 8) ?: return "Jarvald is not at ${route.departure}"
        if (!context.handler.interactions.interactOnLeg(2, npc)) return "could not reach Jarvald"
        return if (context.awaitArrival(leg, 1, 20.seconds)) null else "Jarvald did not land at ${leg.to}"
    }
}
