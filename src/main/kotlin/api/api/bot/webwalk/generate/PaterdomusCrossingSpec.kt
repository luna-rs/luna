package api.bot.webwalk.generate

import api.bot.webwalk.model.Requirements
import api.bot.webwalk.plan.BotConditions
import api.bot.webwalk.walk.crossing.PaterdomusGateCrossing
import api.bot.webwalk.walk.crossing.ConditionalDoorCrossing
import game.content.priestInPeril.PriestInPeril
import game.obj.entrances.PaterdomusGates

/**
 * The native basement gates and upstairs cell door at Paterdomus.
 *
 * @author lare96
 */
object PaterdomusCrossingSpec {
    val GATES = CrossingSpec(PaterdomusGateCrossing.ID, PaterdomusGates.IDS, cost = 4)
    val TEMPLE_DOORS = CrossingSpec(ConditionalDoorCrossing.ID, PriestInPeril.TEMPLE_DOORS,
        requirements = Requirements(flags = setOf(BotConditions.PATERDOMUS_TEMPLE_ENTRY)),
        reverseRequirements = Requirements.NONE, cost = 4)
    val CELL = CrossingSpec(ConditionalDoorCrossing.ID, setOf(PriestInPeril.CELL), cost = 4)
}
