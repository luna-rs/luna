package api.bot.bank

import api.bot.action.SUPPLY_TRIP_TIMEOUT
import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.bot.zone.Zone
import api.predef.world
import io.luna.game.model.Entity
import io.luna.game.model.mob.bot.Bot

/**
 * Gets a bot of a [api.bot.script.ZonedBotScript] to an open bank for the zone it works in.
 *
 * The bot tries, in order: the bank it remembers ([cachedBank]), a bank of the zone's parent that it chooses itself
 * ([BankChoice]), the parent's banks one by one, a banker standing in the zone, and the home bank. From the Wilderness
 * it walks home first.
 *
 * This only reaches the bank and opens it. Why the trip is made, and what the bot does at the open bank, is
 * [BankTrip]'s.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @param allowed Whether the script may act right now.
 * @param safe Waits until the script may act, or says it can't.
 * @author lare96
 */
class BankWalk(private val bot: Bot, private val allowed: () -> Boolean, private val safe: suspend () -> Boolean) {

    /**
     * How getting to a bank went ([reach]).
     */
    sealed interface Reached {

        /**
         * A bank is open.
         */
        data object Open : Reached

        /**
         * The script can't act any more, so nothing was decided.
         */
        data object Interrupted : Reached

        /**
         * The bot isn't at an open bank yet, with nothing having failed: it must wait for peace before it can use the
         * bank, or the bank moved as the bot walked to it.
         */
        data object Retry : Reached

        /**
         * The bot couldn't walk home out of the Wilderness.
         */
        data object Stranded : Reached

        /**
         * No bank could be reached, or the one reached never opened.
         */
        data object NoBank : Reached
    }

    /**
     * The bank the bot remembers for the zone it works in.
     *
     * A bank that [BankChoice] chose is only kept for one trip: the bot chooses again on the next, which is usually the
     * same booth unless someone is at it. A bank that a script sets is kept.
     */
    var cachedBank: Entity? = null

    /**
     * The remembered bank that this class selected for the last trip.
     */
    private var chosenBank: Entity? = null

    /**
     * Whether the bot is left in peace, as it must be to click a bank.
     */
    private fun atPeace(): Boolean = ActionSafety.NON_COMBAT.allows(bot)

    /**
     * Takes the bot to a bank and opens it.
     *
     * @param zone The zone the bot works in.
     * @param parent The zone whose banks the bot uses.
     * @param fromWilderness Whether the trip starts in the Wilderness.
     * @param again Whether the bot comes back to the bank of the trip under way, after a step at the bank that left it,
     * which keeps the bank it chose for the trip.
     */
    suspend fun reach(zone: SubZone, parent: Zone, fromWilderness: Boolean, again: Boolean = false): Reached {
        val handler = bot.actionHandler

        if (fromWilderness) {
            cachedBank = null
            if (!handler.webWalkTo(SubZone.HOME, bank = BankAccess.NONE)) return Reached.Stranded
            if (!atPeace()) return Reached.Retry
            cachedBank = handler.banking.homeBank()
        } else if (cachedBank === chosenBank && !again) {
            cachedBank = null
        }
        if (!again) chosenBank = null

        val bank = cachedBank
        if (bank != null && !bot.bank.isOpen) {
            val targetPosition = bank.position
            // The cached bank can be a long walk from the far end of a dungeon or the Wilderness.
            val reachable = handler.interactions.approach(bank, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                allowed()
            }
            if (!safe()) return Reached.Interrupted
            // An async result belongs to its original positions. Retry rather than route on a stale result.
            if (bank.position != targetPosition) return Reached.Retry
            if (!reachable) {
                bot.log("No web approach confirmed to cached bank. Resolving parent/home route. cachedBank=$bank")
                cachedBank = null
            }
        }

        if (cachedBank == null) {
            bot.log("Choosing a bank of the parent zone. parent=$parent")
            // Travel may leave an attacker; the bank click below waits for peace.
            cachedBank = handler.banking.visit(BankScope.InZone(parent), open = false)
            if (!safe()) return Reached.Interrupted
            chosenBank = cachedBank
        }

        if (cachedBank == null) {
            bot.log("No web trip to a parent bank. Trying its booths directly. parent=$parent, bankCount=${parent.banks.size}")

            // The anchor is a detour when a zone lists an off-site fallback or a bank far from its arrival.
            // Travel straight to those banks rather than visiting the activity hub first.
            val banksElsewhere =
                parent.banks.none { it in parent && it.position.computeLongestDistance(parent.anchor) < 64 }
            if (parent.banks.isNotEmpty() &&
                (banksElsewhere || handler.webWalkTo(zone = parent, bank = BankAccess.COINS))) {
                for (candidate in BankChoice.order(bot, parent.banks)) {
                    if (!safe()) return Reached.Interrupted
                    // Combat activities must be able to leave their attacker before they can click a bank.
                    if (banksElsewhere || !atPeace()) {
                        val reached = handler.interactions.approach(candidate, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                            allowed()
                        }
                        if (!safe()) return Reached.Interrupted
                        if (!reached) {
                            bot.log("No web approach confirmed to parent bank. parent=$parent, bank=$candidate")
                            break
                        }
                    }
                    if (!atPeace()) return Reached.Retry
                    if (handler.banking.openNative(candidate) { atPeace() }) {
                        cachedBank = candidate
                        chosenBank = cachedBank
                        bot.log("Cached candidate selected. parent=$parent, bank=$candidate")
                        break
                    }
                }
            }

            if (cachedBank == null) {
                bot.log("No parent bank could be interacted with. parent=$parent, bankCount=${parent.banks.size}")
                bot.log("Trying to find banking NPC.")
                val npc = world.locator.findNpcs(zone.inside, zone.area.tileRadius)
                { it.def().actions.any { action -> action.equals("Bank", ignoreCase = true) } }.firstOrNull()
                if (npc != null) {
                    if (!atPeace()) {
                        handler.interactions.approach(npc, timeout = SUPPLY_TRIP_TIMEOUT, allowOutOfView = true) {
                            allowed()
                        }
                    }
                    if (!atPeace()) return Reached.Retry
                    bot.log("Banking NPC ${npc.id} found!")
                    if (handler.banking.openNative(npc) { atPeace() }) {
                        cachedBank = npc
                        chosenBank = cachedBank
                    }
                }
                if (cachedBank == null) {
                    bot.log("Could not access parent bank anchors. Falling back to home bank. parent=$parent")
                    if (handler.webWalkTo(zone = SubZone.HOME, bank = BankAccess.COINS)) {
                        cachedBank = handler.banking.homeBank()
                        chosenBank = cachedBank
                        bot.log("Home bank fallback result. cachedBank=$cachedBank")
                    } else {
                        bot.log("Home bank fallback failed. Could not travel to home subzone.")
                    }
                }
            }
        }

        if (cachedBank == null) {
            bot.log("Banking aborted because no usable bank was resolved. activeZone=$zone")
            return Reached.NoBank
        }

        if (!atPeace()) return Reached.Retry
        bot.log("Preparing to interact with bank. cachedBank=$cachedBank, bankOpen=${bot.bank.isOpen}")
        if (!bot.bank.isOpen && !handler.banking.openNative(cachedBank!!) { atPeace() }) {
            bot.log("Banking aborted because the bank never opened. Clearing cached bank. cachedBank=$cachedBank")
            cachedBank = null
            return Reached.NoBank
        }
        return Reached.Open
    }
}
