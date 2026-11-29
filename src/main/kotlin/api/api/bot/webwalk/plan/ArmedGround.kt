package api.bot.webwalk.plan

import api.bot.webwalk.model.EdgeType

/**
 * Ground where monsters attack that have killed a bot before, and that it could beat with the best weapon it owns. A
 * trip over this ground withdraws that weapon when the bot doesn't carry it (see [TripNeeds]), and the bot wields it
 * before it sets off.
 *
 * @property ground The reach of those monsters.
 * @property weapon The weapon, or `null` if the bot already wields it, or can't get it from where it plans.
 *
 * @author TheLining
 */
data class ArmedGround(val ground: AvoidedGround, val weapon: Int?) {

    companion object {

        /**
         * No ground to be armed for.
         */
        val NONE = ArmedGround(AvoidedGround.NONE, null)
    }

    /**
     * Determines if a plan walks over the ground.
     */
    fun crossedBy(plan: WebWalkPlan): Boolean =
        !ground.isEmpty && plan.legs.any { it.type == EdgeType.WALK && ground.crosses(it.from, it.to) }
}
