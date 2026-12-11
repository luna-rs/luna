package api.bot.webwalk.walk.crossing

import api.bot.webwalk.plan.PlanLeg
import api.bot.webwalk.walk.LegContext
import game.obj.entrances.EvilChickenLair
import io.luna.game.model.mob.interact.InteractionPolicy

/**
 * Offers a carried raw chicken to the Zanaris shrine through its native item-on-object action.
 *
 * @author lare96
 */
object EvilChickenShrineCrossing : CrossingHandler {
    const val ID = "evil_chicken_shrine"

    override suspend fun cross(context: LegContext, leg: PlanLeg): String? {
        if (context.arrived(leg, 0)) return null
        val position = leg.action?.objectPosition ?: return "the Chicken Shrine has no position"
        val bot = context.bot
        context.walk(leg.from, 0)?.let { return it }
        if (!context.closeLeftoverWindows()) return "could not close the open interface"
        val shrine = context.find(position, EvilChickenLair.SHRINE) ?: return "the Chicken Shrine is missing"
        if (!bot.world.collisionManager.reached(bot, shrine, InteractionPolicy.STANDARD_SIZE)) {
            return "could not reach the Chicken Shrine"
        }
        val index = bot.inventory.computeIndexForId(EvilChickenLair.RAW_CHICKEN)
        if (index < 0) return "no raw chicken to offer"
        bot.output.useItemOnObject(index, EvilChickenLair.RAW_CHICKEN, shrine)
        return if (context.awaitArrival(leg, 0)) null else "the Chicken Shrine did not send the bot into the lair"
    }
}
