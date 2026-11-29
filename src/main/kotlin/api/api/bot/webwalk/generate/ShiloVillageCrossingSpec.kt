package api.bot.webwalk.generate

import api.bot.webwalk.model.Requirements
import api.bot.webwalk.walk.crossing.ShiloVillageTravelCrossing
import game.obj.entrances.ShiloVillageTravel
import io.luna.game.model.Position

/**
 * The two native cart journeys connecting Shilo Village with Brimhaven.
 *
 * @author lare96
 */
object ShiloVillageCrossingSpec {

    /**
     * Asks for the smallest native fare. The driver charges five percent of the coins carried, at least ten, so ten
     * coins always pay for a ride. Asking for the most it can charge left a bot that had banked in Shilo with fewer
     * than two hundred coins no way out.
     */
    val TRAVEL = CrossingSpec(ShiloVillageTravelCrossing.ID,
        setOf(ShiloVillageTravel.BRIMHAVEN_CART, ShiloVillageTravel.SHILO_CART),
        Requirements(coins = ShiloVillageTravel.MIN_FARE), bidirectional = false, cost = 6,
        placements = listOf(
            CrossingPlacement(ShiloVillageTravel.BRIMHAVEN_CART, Position(2777, 3211),
                ShiloVillageTravel.BRIMHAVEN, ShiloVillageTravel.SHILO),
            CrossingPlacement(ShiloVillageTravel.SHILO_CART, Position(2831, 2952),
                ShiloVillageTravel.SHILO, ShiloVillageTravel.BRIMHAVEN)))
}
