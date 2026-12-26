package api.bot.webwalk.walk

import api.bot.webwalk.model.SpecialTeleport

import api.bot.Suspendable.waitFor
import api.bot.action.BotActionHandler
import api.bot.webwalk.model.EdgeType
import api.bot.webwalk.model.TeleportKind
import api.bot.webwalk.plan.AvoidedGround
import api.bot.webwalk.plan.BotCapabilities
import api.bot.webwalk.plan.CapabilitySnapshot
import api.bot.webwalk.plan.PlanLeg
import api.bot.webwalk.plan.TeleportAvailability
import api.bot.webwalk.plan.WebWalkPlan
import api.bot.webwalk.walk.crossing.CrossingHandlers
import api.bot.webwalk.walk.ship.ShipVoyage
import api.predef.*
import api.predef.ext.*
import engine.obj.Hatch
import game.item.degradable.jewellery.TeleportJewellery
import game.skill.magic.teleportSpells.TeleportSpell
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.path.route.RoutePathfinder
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.`object`.GameObject

/**
 * Takes a bot along a [WebWalkPlan], one leg at a time, until it is at the destination.
 *
 * - Walks go through the navigator of the bot. A walk that is followed by another walk is let go of a few tiles short, so
 *   that the bot doesn't stop between them.
 * - Doors, gates and curtains are opened if they are closed, and then walked through. If another bot opened the door in the
 *   meantime, that's fine. A walk to a door that is open, or opens on the way, is let go of a few tiles short like a walk
 *   followed by another, and a walk through a door can hand off as soon as the bot reaches its exit tile.
 *   Several bots at one door also need this:
 *   the open leaf can stand in the way of the tile in front of the door.
 * - Ladders and stairs are climbed with the option that the plan says, and when that is "Climb" the bot also chooses up or
 *   down in the dialogue that asks.
 * - Trapdoors are opened if they are closed, then climbed down.
 * - Cave and dungeon entrances are used with the option that the plan says, which never asks anything.
 * - Teleports are cast, rubbed or typed as a player would. Fairy rings are not supported yet, so a plan with one fails
 *   when it gets to it.
 * - Ships are boarded by talking to their crew and left by their gangplank, see
 *   [api.bot.webwalk.walk.ship.ShipVoyage].
 * - Crossings, such as the Al Kharid toll gate, are left to the [api.bot.webwalk.walk.crossing.CrossingHandler] that the
 *   data names.
 *
 * Before a leg that has requirements the bot is checked against them again, because it may have spent or dropped what it
 * needed since the trip was planned.
 *
 * Nothing is retried beyond a door that fails to open, and the walk stops at the first leg that fails. The bot is also done
 * as soon as it is within the radius of the destination, even if the plan has legs left.
 *
 * A plan that walks over [danger] saves the bot's run energy for it: the bot walks up to it, runs through it, and runs
 * again once past the last of it. A bot under attack runs anyway.
 *
 * @param bot The bot.
 * @param handler The actions of the bot.
 * @param destination Where the bot is going.
 * @param radius How close to the destination, in tiles on the same plane, is close enough.
 * @param danger The reach of monsters that the bot runs past (see [api.bot.action.BotRoadDanger.dangerGround]).
 *
 * @author Hydrozoa
 */
class WebWalkExecutor(private val bot: Bot,
                      private val handler: BotActionHandler,
                      private val destination: Position,
                      private val radius: Int = 0,
                      private val danger: AvoidedGround = AvoidedGround.NONE,
                      private val pathfinder: RoutePathfinder? = null) {

    companion object {

        /**
         * How long to wait for a door to open, a ladder to be climbed, or a dialogue to show.
         */
        private val ACTION_TIMEOUT = LegContext.ACTION_TIMEOUT

        /**
         * How many times a door is tried before giving up on it.
         */
        private const val DOOR_ATTEMPTS = 3

        /**
         * How close, in tiles, a bot has to be to the end of a walk for it to carry on with another walk, or through a door
         * that is open.
         */
        private const val WALK_SLACK = 3

        /**
         * Determines if a climb goes up, according to where it starts and where it ends.
         *
         * A climb changes the plane, or else it goes into or out of a dungeon, which is 6400 tiles north of the surface.
         */
        fun isUp(from: Position, to: Position): Boolean {
            if (from.z != to.z) {
                return to.z > from.z
            }
            val north = to.y - from.y
            return if (Math.abs(north) > 3000) north < 0 else true
        }

        /**
         * Finds the number of the menu option of an object, from 1, which is the first one that has a name.
         *
         * @param actions The actions of the object.
         * @param name The name of the option wanted, with any case.
         * @return The number of the option, or `null` if the object has none of that name, or it is past the third.
         */
        fun optionNumber(actions: List<String?>, name: String): Int? {
            val index = actions.indexOfFirst { it != null && it.equals(name, ignoreCase = true) }
            return if (index in 0..2) index + 1 else null
        }
    }

    /**
     * What the bot is moved about with, which the crossing handlers use too.
     */
    private val context = LegContext(bot, handler, pathfinder)

    /**
     * Takes the bot along a plan.
     *
     * @param plan The plan.
     * @return How it went.
     */
    suspend fun execute(plan: WebWalkPlan): WebWalkResult {
        val lastDanger = if (danger.isEmpty) -1 else
            plan.legs.indexOfLast { it.type == EdgeType.WALK && danger.crosses(it.from, it.to) }
        for ((index, leg) in plan.legs.withIndex()) {
            if (atDestination()) {
                return done(plan, index, "Arrived early, before leg ${index + 1} of ${plan.legs.size}.")
            }
            if (pathfinder != null && !restrictedLeg(leg)) {
                return WebWalkResult(false, "The leg is outside the movement bounds.", plan, index,
                    failure = WebWalkFailure.EXECUTION)
            }
            if (leg.type == EdgeType.WALK && index <= lastDanger) {
                pace(leg)
            } else if (index == lastDanger + 1 && lastDanger >= 0) {
                handler.widgets.clickRunning(true)
            }
            val next = plan.legs.getOrNull(index + 1)
            val requirementsFailure = unmet(leg)
            val failure = requirementsFailure ?: when (leg.type) {
                EdgeType.WALK -> walk(leg.to, next)
                EdgeType.DOOR, EdgeType.GATE, EdgeType.CURTAIN -> crossDoor(leg, next)
                EdgeType.CROSSING -> crossing(leg)
                EdgeType.LADDER, EdgeType.STAIR, EdgeType.ENTRANCE -> climb(leg)
                EdgeType.TRAPDOOR -> climbTrapdoor(leg)
                EdgeType.TELEPORT -> teleport(leg)
                EdgeType.SHIP -> ShipVoyage.sail(context, leg)
                else -> "${leg.type} legs are not supported yet"
            }
            if (failure != null) {
                return WebWalkResult(false, "Leg ${index + 1} of ${plan.legs.size} (${leg.type} to ${leg.to}) failed: " +
                        failure, plan, index, failure = when {
                            context.interrupted -> WebWalkFailure.INTERRUPTED
                            requirementsFailure == null -> WebWalkFailure.EXECUTION
                            else -> null
                        })
            }
        }
        if (!atDestination()) {
            return WebWalkResult(false, "The plan is done, but the bot is at ${bot.position}, not near $destination.",
                                 plan, plan.legs.size, failure = WebWalkFailure.EXECUTION)
        }
        return done(plan, plan.legs.size, "Arrived.")
    }

    /**
     * Runs over [danger] and walks up to it, or runs anyway while something attacks the bot.
     */
    private fun pace(leg: PlanLeg) {
        val run = danger.crosses(leg.from, leg.to) || bot.combat.inCombat()
        if (bot.walking.isRunning != run) {
            handler.widgets.clickRunning(run)
        }
    }

    private fun restrictedLeg(leg: PlanLeg): Boolean {
        val finder = checkNotNull(pathfinder)
        if (bot.position.z != leg.to.z || !finder.supports(bot.position, leg.to) || !finder.allows(leg.to)) return false
        return when (leg.type) {
            EdgeType.WALK -> true
            EdgeType.DOOR, EdgeType.GATE, EdgeType.CURTAIN ->
                bot.position == leg.from && finder.allows(leg.from) &&
                    leg.action?.objectPosition?.let { it.z == leg.from.z && finder.allows(it) } == true
            else -> false
        }
    }

    /**
     * Stops the bot within the arrival radius and reports success. Clear the old steps before cancellation
     * callbacks can start another move.
     */
    private fun done(plan: WebWalkPlan, legs: Int, message: String): WebWalkResult {
        bot.walking.clear()
        bot.navigator.cancel()
        return WebWalkResult(true, message, plan, legs)
    }

    /**
     * Determines if the bot is close enough to the destination.
     */
    private fun atDestination(): Boolean =
        bot.position.z == destination.z && bot.position.computeLongestDistance(destination) <= radius

    /**
     * Determines if the bot is within a number of tiles of a position, on the same plane.
     */
    private fun near(position: Position, tiles: Int): Boolean = context.near(position, tiles)

    /**
     * Checks that the bot still meets the requirements of a leg, because it may have spent or dropped what it needed since
     * the trip was planned. Only what the bot carries counts, never its bank: a trip that was planned with the bank has
     * withdrawn what it needs by now.
     *
     * @return `null` if it does, or why it doesn't.
     */
    private fun unmet(leg: PlanLeg): String? {
        if (leg.requirements.isEmpty || BotCapabilities.snapshot(bot).meets(leg.requirements)) {
            return null
        }
        val coins = if (leg.requirements.coins > 0) " (it has ${bot.inventory.computeAmountForId(CapabilitySnapshot.COINS)} coins)" else ""
        return "the bot no longer meets ${leg.requirements}$coins"
    }

    /**
     * Walks to a position, handing off early to another walk or a nearby open door.
     *
     * @param target The position.
     * @param next The leg after this walk, if there is one.
     * @return `null` if the bot got there, or why it didn't.
     */
    private suspend fun walk(target: Position, next: PlanLeg?): String? {
        if (pathfinder != null) return context.walk(target, 0, ::atDestination)
        val door = when (next?.type) {
            EdgeType.DOOR, EdgeType.GATE, EdgeType.CURTAIN -> next.action
            else -> null
        }
        val closedId = door?.objectId
        val doorPosition = door?.objectPosition
        if (closedId == null || doorPosition == null) {
            return context.walk(target, if (next?.type == EdgeType.WALK) WALK_SLACK else 0, ::atDestination)
        }

        fun canCross() = near(target, WALK_SLACK) && find(doorPosition, closedId) == null
        if (canCross()) {
            return null
        }
        val failure = context.walk(target, 0) { atDestination() || canCross() }
        return if (failure != null && !context.interrupted && canCross()) null else failure
    }

    /**
     * Finds an object by position and one of its ids, or `null` if it is not there.
     */
    private fun find(position: Position, vararg ids: Int): GameObject? = context.find(position, *ids)

    /**
     * Crosses a crossing with the handler that its data names.
     *
     * @return `null` if the bot got through, or why it didn't.
     */
    private suspend fun crossing(leg: PlanLeg): String? {
        val name = leg.action?.handler ?: return "the leg has no handler"
        val crossingHandler = CrossingHandlers.forId(name) ?: return "there is no crossing handler '$name'"
        return crossingHandler.cross(context, leg)
    }

    /**
     * Opens a door, gate or curtain if it is closed, and walks through it.
     *
     * @param leg The leg through the door.
     * @param next The leg after it, or `null` if it is the last. Another walk can start as soon as the bot is on the exit tile.
     * @return `null` if the bot got through, or why it didn't.
     */
    private suspend fun crossDoor(leg: PlanLeg, next: PlanLeg?): String? {
        val action = leg.action ?: return "the leg has no object"
        val closedId = action.objectId ?: return "the leg has no object id"
        val position = action.objectPosition ?: return "the leg has no object position"
        val onward = next?.type == EdgeType.WALK
        var lastProblem = "the door did not open"
        repeat(DOOR_ATTEMPTS) {
            val door = find(position, closedId)
            if (door != null) {
                val interacted = if (pathfinder == null) handler.interactions.interactOnLeg(1, door)
                else handler.interactions.interactLocally(1, door, timeout = ACTION_TIMEOUT) {
                    pathfinder.allows(bot.position) && pathfinder.allows(leg.to) && pathfinder.allows(position)
                }
                if (!interacted) {
                    lastProblem = "could not reach the door $closedId at $position"
                    return@repeat
                }
                if (!waitFor(ACTION_TIMEOUT) { find(position, closedId) == null }) {
                    lastProblem = "the door $closedId at $position did not open"
                    return@repeat
                }
            }
            if (onward && context.arrived(leg, 0)) {
                return null
            }
            val failure = context.walk(leg.to, 0) { atDestination() || (onward && context.arrived(leg, 0)) }
            if (failure == null) {
                return null
            }
            if (context.interrupted) return failure
            lastProblem = failure
        }
        return lastProblem
    }

    /**
     * Climbs a ladder or staircase, or uses an entrance.
     *
     * @return `null` if the bot arrived, or why it didn't.
     */
    private suspend fun climb(leg: PlanLeg): String? {
        val action = leg.action ?: return "the leg has no object"
        val id = action.objectId ?: return "the leg has no object id"
        val position = action.objectPosition ?: return "the leg has no object position"
        val obj = find(position, id) ?: return "there is no object $id at $position"
        val name = action.option ?: "Climb"
        val option = optionNumber(obj.def().actions, name) ?: return "object $id has no '$name' option"

        if (!handler.interactions.interactOnLeg(option, obj)) {
            return "could not reach the object $id at $position"
        }
        if (EntranaCaveWarning.handles(id, position, name)) {
            return EntranaCaveWarning.enter(context, leg)
        }
        if (leg.type == EdgeType.ENTRANCE) {
            // An entrance's "Climb" doesn't ask which way, and some only move the bot a few tiles.
            return if (context.awaitArrival(leg, context.landingSlack(leg))) null else
                "the bot did not arrive near ${leg.to}, it is at ${bot.position}"
        }
        if (name.equals("Climb", ignoreCase = true)) {
            // "Climb" asks which way, unless the bot is already on its way.
            waitFor(ACTION_TIMEOUT) { bot.overlays[OptionDialogue::class] != null || arrived(leg) }
            if (!arrived(leg) && !handler.widgets.clickDialogueOption(if (isUp(leg.from, leg.to)) 1 else 2)) {
                return "could not choose a direction"
            }
        }
        val arrived = awaitArrival(leg)
        return if (arrived) null else
            "the bot did not arrive near ${leg.to}, it is at ${bot.position}"
    }

    /**
     * Opens a trapdoor or manhole if it is closed, then climbs down it.
     *
     * @return `null` if the bot arrived, or why it didn't.
     */
    private suspend fun climbTrapdoor(leg: PlanLeg): String? {
        val action = leg.action ?: return "the leg has no object"
        val id = action.objectId ?: return "the leg has no object id"
        val position = action.objectPosition ?: return "the leg has no object position"
        val trapdoor = Hatch.forObject(id) ?: return "object $id is not a known trapdoor"
        val ids = listOfNotNull(trapdoor.closed, trapdoor.open).toIntArray()

        var obj = find(position, *ids) ?: return "there is no trapdoor $id at $position"
        if (obj.id == trapdoor.closed) {
            if (!handler.interactions.interactOnLeg(1, obj)) {
                return "could not reach the trapdoor at $position"
            }
            if (!waitFor(ACTION_TIMEOUT) { find(position, trapdoor.open) != null }) {
                return "the trapdoor at $position did not open"
            }
            obj = find(position, trapdoor.open) ?: return "the trapdoor at $position closed again"
        }
        if (!handler.interactions.interactOnLeg(1, obj)) {
            return "could not reach the open trapdoor at $position"
        }
        val arrived = awaitArrival(leg)
        return if (arrived) null else
            "the bot did not arrive near ${leg.to}, it is at ${bot.position}"
    }

    /**
     * Teleports the bot by casting a spell or using an owned teleport item.
     *
     * The teleport spells and jewellery are taken from the game, and so are the ways that they are used: a spell is cast by
     * clicking its button, jewellery is rubbed and a destination is chosen from the dialogue that it opens.
     * The jewellery is taken out of the equipment into the inventory if it is worn, as it is only
     * rubbed from there.
     *
     * @return `null` if the bot arrived, or why it didn't.
     */
    private suspend fun teleport(leg: PlanLeg): String? {
        val teleport = leg.teleport ?: return "the leg has no teleport"
        // Rub only from the inventory. Never bank the current load to make room for a worn piece.
        var restoreSlot = -1
        when (teleport.kind) {
            TeleportKind.SPELL -> {
                val spell = TeleportSpell.named(teleport.key)
                    ?: return "there is no spell '${teleport.key}'"
                bot.output.clickButton(spell.button)
            }

            TeleportKind.HOME -> return "the home command is no longer available"
            TeleportKind.SPECIAL -> {
                val special = SpecialTeleport.named(teleport.key) ?: return "unknown native teleport item"
                if (special.charges(bot) <= 0) return "no carried ${special.name.lowercase()} charge"
                var id = special.pieces.keys.firstOrNull { bot.inventory.contains(it) }
                if (id == null) {
                    val worn = special.pieces.keys.firstOrNull { bot.equipment.contains(it) }
                        ?: return "the planned native teleport item is not carried"
                    val slot = bot.equipment.computeIndexForId(worn)
                    if (slot < 0 || bot.inventory.computeRemainingSize() == 0 ||
                        !handler.equipment.unequip(slot) || !bot.inventory.contains(worn))
                        return "the native teleport item could not be taken off without a bank detour"
                    id = worn
                }
                if (special.charges(bot) <= 0 || !handler.inventory.clickItem(special.option, id))
                    return "the native teleport item could not be activated"
            }
            TeleportKind.JEWELLERY -> {
                val jewellery = TeleportJewellery.named(teleport.key) ?: return "unknown teleport jewellery"
                if (jewellery.chargedSlot(bot.inventory) < 0) {
                    restoreSlot = jewellery.chargedSlot(bot.equipment)
                    if (restoreSlot < 0 || !handler.equipment.unequip(restoreSlot)) {
                        return "no room to rub the equipped jewellery"
                    }
                }
                val failure = useJewellery(jewellery, teleport.option)
                if (failure != null) {
                    return failure
                }
            }
        }
        val arrived = awaitArrival(leg)
        if (arrived && restoreSlot >= 0 && bot.equipment[restoreSlot] == null) {
            // The charge was spent on landing. The id may have changed or the piece may have crumbled.
            val jewellery = TeleportJewellery.named(teleport.key)
            val slot = jewellery?.chargedSlot(bot.inventory) ?: -1
            if (slot >= 0) bot.inventory[slot]?.let { handler.equipment.equip(it.id) }
        }
        return if (arrived) null else
            "the teleport ${teleport.id} did not take the bot near ${leg.to}, it is at ${bot.position}"
    }

    /**
     * Rubs a piece of teleport jewellery and chooses a destination.
     *
     * @param jewellery The piece to rub.
     * @param option The number of the destination, from 1.
     * @return `null` if the destination was chosen, or why it wasn't.
     */
    private suspend fun useJewellery(jewellery: TeleportJewellery, option: Int?): String? {
        val choice = option ?: return "the teleport has no destination option"
        val slot = jewellery.chargedSlot(bot.inventory)
        val item = if (slot >= 0) bot.inventory[slot] else null
        if (item == null) return "no charged teleport jewellery in the inventory"
        if (!handler.inventory.clickItem(4, item.id, slot)) {
            return "could not rub ${item.name}"
        }
        if (!waitFor(ACTION_TIMEOUT) { OptionDialogue::class in bot.overlays }) {
            return "the destinations of ${item.name} were not shown"
        }
        return if (handler.widgets.clickDialogueOption(choice)) null else "could not choose destination $choice"
    }

    /**
     * Determines if the bot has landed where a climb leads.
     */
    private fun arrived(leg: PlanLeg): Boolean = context.arrived(leg)

    /**
     * Waits until the bot has landed where a climb leads and is free to move again. The climb locks the bot until it is
     * done, and a walk that starts while it is locked is dropped, which is why being in place is not enough.
     *
     * @return `true` if the bot landed and was free before the timeout.
     */
    private suspend fun awaitArrival(leg: PlanLeg): Boolean = context.awaitArrival(leg)
}
