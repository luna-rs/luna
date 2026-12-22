package game.obj.crossings

import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType

/**
 * The boat between the boathouse of Burgh de Rott and the ruined south end of the wall around Meiyerditch.
 *
 * TODO Once Darkness of Hallowvale is added, the boat and its chute have to be repaired first.
 *
 * @author cbartram
 */
internal object MeiyerditchBoat {

    /**
     * The boat in the boathouse.
     */
    const val BURGH_BOAT = 12944

    val BURGH_LANDING = Position(3522, 3178)

    /**
     * The boat off Meiyerditch, where a player stands on board.
     */
    val MEIYERDITCH_LANDING = Position(3605, 3161, 1)

    /**
     * The boat off Meiyerditch lies between rocks and can be boarded from the end of the wall.
     */
    val POLICY = InteractionPolicy(InteractionType.DISTANCE, 5)

    fun toMeiyerditch(plr: Player) = Entrances.travel(plr, MEIYERDITCH_LANDING, "You push the boat into the water...",
                                                      delay = 3, arrival = "...and land at the ruined city wall.")

    fun toBurgh(plr: Player) = Entrances.travel(plr, BURGH_LANDING, "You board the boat...", delay = 3,
                                                arrival = "...and arrive in Burgh de Rott.")
}
