package game.npc.spawn.ferries

import game.obj.entrances.Entrances
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * The people who sail players to the imported map areas and back. Fares are those of the Old School RuneScape wiki.
 *
 * @property npc The Old School number of the NPC.
 * @property landing Where its passengers go ashore.
 * @property fare The coins that a trip costs.
 * @property offer What it says to somebody who asks.
 * @property arrival The message at the end of the trip.
 * @author cbartram
 */
enum class Ferryman(val npc: Int, val landing: Position, val fare: Int, val offer: String, val arrival: String) {

    ANDRAS_AT_PORT_PHASMATYS(8267, Position(3661, 3278), 10_000,
                             "I can row you to Slepe for 10,000 coins. It's a rough crossing.", "...and arrive in Slepe."),
    ANDRAS_AT_SLEPE(8268, Position(3670, 3537), 0, "Seen enough? I'll take you back to Port Phasmatys for nothing.",
                    "...and arrive outside Port Phasmatys."),
    COLIN_AT_RIMMINGTON(1064, Position(2577, 2836, 1), 0, "Fancy a trip to Corsair Cove? Mind the deck, I've just scrubbed it.",
                        "...and arrive at Corsair Cove."),
    COLIN_AT_CORSAIR_COVE(7980, Position(2921, 3226), 0, "Back to Rimmington? I'll cast off as soon as you say so.",
                          "...and arrive outside Rimmington."),
    SATHWOOD_AT_AL_KHARID(10610, Position(3148, 2842), 0, "Off to the ruins of Unkah? Hop on, it costs you nothing.",
                          "...and arrive in the ruins of Unkah."),
    NATHWOOD_AT_UNKAH(10611, Position(3272, 3144), 0, "Back to Al Kharid? Hop on, it costs you nothing.",
                      "...and arrive in Al Kharid.");

    /**
     * Takes the fare from [plr] and sails, or says what is missing.
     */
    fun sail(plr: Player) {
        if (fare > 0 && !plr.inventory.remove(Item(995, fare))) {
            plr.sendMessage("You need ${"%,d".format(fare)} coins for the trip.")
            return
        }
        Entrances.travel(plr, landing, "You board the boat...", delay = 3, arrival = arrival)
    }
}
