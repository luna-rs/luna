package api.bot.action

import api.bot.SuspendableCondition
import engine.bank.Banking
import game.skill.runecrafting.enterAltar.Altar
import game.obj.entrances.PortPhasmatysBarrier
import game.obj.doors.ArdougneWallDoors
import io.luna.game.model.mob.bot.Bot
import api.predef.*
import api.bot.webwalk.walk.WebWalkFailure
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.LocalEntity
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationRequest
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import io.luna.net.msg.`in`.GroundItemClickMessageReader
import io.luna.net.msg.`in`.NpcClickMessageReader
import io.luna.net.msg.`in`.ObjectClickMessageReader
import io.luna.net.msg.`in`.PlayerClickMessageReader
import kotlinx.coroutines.future.await
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Handles bot-driven entity interaction actions.
 *
 * This action handler is responsible for making a [Bot] interact with players, NPCs, game objects, and ground items
 * using the same packet path that a real client click would normally use.
 *
 * If the target is not currently reachable, the handler first uses the web-walker to reach a collision-checked interaction
 * distance. Once movement has completed, the correct interaction packet is sent based on the runtime type of the target.
 *
 * @param bot The bot that will perform the interactions.
 * @param handler The parent bot action handler that owns this interaction handler.
 * @author lare96
 */
class BotInteractionActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    companion object {
        /**
         * How many times a local walk is started within one tick, when something cancels it before the bot moves.
         */
        private const val LOCAL_WALK_STARTS = 3
    }

    /**
     * Matches the native attack packet or an explicitly configured combat menu action such as Destroy.
     * Cache menu indexes skip the separate attack packet at option three.
     */
    internal fun combatClick(option: Int, target: Entity): Boolean {
        if (target !is Npc) return false
        if (option == 3) return true
        val action = target.combatDef().attackOption ?: "Attack"
        if (action == "Attack") return false
        val index = if (option < 3) option - 1 else option - 2
        return target.def().actions.getOrNull(index) == action
    }

    /**
     * Uses native projectile reach for configured combat actions as well as the separate Attack packet.
     */
    internal fun interactionPolicy(option: Int, target: Entity): InteractionPolicy = when {
        target is GroundItem && option == 1 -> InteractionPolicy.GROUND_ITEM_PICKUP_BIF.apply(bot, target)
        target is GameObject && option == 1 && target.id == Altar.WATER.portal -> Altar.WATER.portalPolicy
        target is GameObject && option == 1 && target.id == PortPhasmatysBarrier.ID -> PortPhasmatysBarrier.POLICY
        target is GameObject && option == 1 && target.id in ArdougneWallDoors.IDS -> ArdougneWallDoors.POLICY
        combatClick(option, target) -> bot.combat.getDefaultAttack(target as Npc)?.interactionPolicy
            ?: InteractionPolicy.STANDARD_SIZE
        target is Npc && option in 1..2 && target.id in Banking.bankingNpcs -> Banking.BANKER_POLICY
        else -> InteractionPolicy.STANDARD_SIZE
    }

    /**
     * Valid stand tiles, checked with exactly the policy used by the eventual player packet.
     * The square covers both orientations of a rectangular object; collision selects its usable faces.
     */
    internal fun interactionStands(target: Entity, policy: InteractionPolicy): List<Position> {
        val anchor = target.position
        if (policy.distance == 0) return listOf(anchor)
        val size = maxOf(1, target.sizeX(), target.sizeY())
        val reach = maxOf(1, policy.distance)
        return buildList {
            for (x in anchor.x - reach..anchor.x + size - 1 + reach)
                for (y in anchor.y - reach..anchor.y + size - 1 + reach) {
                    val stand = Position(x, y, anchor.z)
                    if (world.collisionManager.reached(stand, target, policy)) add(stand)
                }
        }
    }

    /**
     * Approaches through the web, then confirms native collision reach. Moving targets are replanned
     * at most three times within one deadline. Target loss, caller safety, cancellation and locks
     * abort the trip; a walking lock still permits interaction with an already reached target. While
     * the walk runs, a lock is waited out, since teleport and climb legs lock the bot until they land.
     * Approaches cannot acquire bank supplies or disable those caller checks.
     */
    suspend fun approach(target: Entity, policy: InteractionPolicy = InteractionPolicy.STANDARD_SIZE,
                         timeout: Duration = 90.seconds, allowOutOfView: Boolean = false,
                         canContinue: () -> Boolean = { true }): Boolean =
        approach(target, policy, timeout, allowOutOfView, canContinue) { handler.webWalkToAny(it) }

    /**
     * Approaches like [approach], and calls [onNoRoute] when the web has no trip to any tile next to [target] for what
     * the bot carries. Other failures, such as an interrupted walk or a target that is gone, do not call it.
     */
    internal suspend fun approachReportingRoute(target: Entity, timeout: Duration, onNoRoute: () -> Unit,
                                                canContinue: () -> Boolean): Boolean =
        approach(target, InteractionPolicy.STANDARD_SIZE, timeout, allowOutOfView = true, canContinue) { stands ->
            val result = handler.webWalkToAnyResult(stands)
            if (result.failure == WebWalkFailure.NO_ROUTE) onNoRoute()
            result.success
        }

    private suspend fun approach(target: Entity, policy: InteractionPolicy, timeout: Duration, allowOutOfView: Boolean,
                                 canContinue: () -> Boolean,
                                 walkToAny: suspend (List<Position>) -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        fun eligible(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive && !bot.isLocked &&
                (!bot.walking.isLocked || bot.walking.isEmpty && world.collisionManager.reached(bot, target, policy)) &&
                target.state == EntityState.ACTIVE && canContinue() &&
                (target !is Mob || target.isAlive && (allowOutOfView || target.isViewableFrom(bot)))
        repeat(3) {
            if (!eligible()) return@withTimeoutOrNull false
            if (world.collisionManager.reached(bot, target, policy) && bot.walking.isEmpty) {
                return@withTimeoutOrNull true
            }
            val anchor = target.position
            val stands = interactionStands(target, policy)
            if (stands.isEmpty()) return@withTimeoutOrNull false
            val walked = coroutineScope {
                val walk = async(start = CoroutineStart.UNDISPATCHED) { walkToAny(stands) }
                try {
                    while (!walk.isCompleted) {
                        // The walk's own teleport and climb legs lock the bot until it lands; judge it once it's free.
                        if (!bot.isLocked && !eligible()) { walk.cancelAndJoin(); return@coroutineScope false }
                        // Resumes as soon as the walk ends; otherwise rechecks eligibility next tick.
                        withTimeoutOrNull(600) { walk.join() }
                    }
                    walk.await()
                } finally { walk.cancel() }
            }
            if (!walked || !eligible()) return@withTimeoutOrNull false
            if (world.collisionManager.reached(bot, target, policy) && bot.walking.isEmpty) {
                return@withTimeoutOrNull true
            }
            if (target.position == anchor) return@withTimeoutOrNull false
        }
        false
    } == true

    /**
     * Primitive used only while WebWalker is already executing a door/crossing/ship leg.
     * Starting a new web trip here would recursively plan the very obstacle being opened.
     */
    internal suspend fun interactOnLeg(option: Int, target: Entity?): Boolean =
        interactLocally(option, target, timeout = 10.seconds)

    /**
     * Approaches an object in the current scene using its native collision policy, then sends the ordinary click.
     */
    internal suspend fun interactLocally(option: Int, target: Entity?, timeout: Duration = 20.seconds,
                                         allowed: () -> Boolean = { true }): Boolean =
        withTimeoutOrNull(timeout) { interact(option, target, local = true, allowed = allowed) } == true

    /**
     * Reaches a nearby target without opening a web route or assuming it stays in reach after a click.
     *
     * Closing a window or a dialogue cancels the walk that is under way, even if the click for it was sent earlier, or
     * comes from the cleanup of a script that was just paused. A walk that ends in the tick it began never moved the
     * bot, so it is started again, unless something else is walking the bot by then.
     */
    internal suspend fun approachLocally(target: Entity, policy: InteractionPolicy): Boolean {
        repeat(LOCAL_WALK_STARTS) {
            val started = world.currentTick
            if (walkLocally(target, policy)) return true
            if (world.currentTick != started || bot.navigator.currentPending != null) return false
        }
        return false
    }

    private suspend fun walkLocally(target: Entity, policy: InteractionPolicy): Boolean {
        val request = NavigationRequest.builder(bot).async(true).continuous(false).policy(policy).target(target)
        val pending = bot.navigator.submit(request.build())
        try {
            return pending.await() == NavigationResult.REACHED && world.collisionManager.reached(bot, target, policy)
        } catch (e: CancellationException) {
            // Only the walk was cancelled, not the script that waits for it.
            if (pending.isCancelled && currentCoroutineContext().isActive) return false
            if (bot.navigator.currentPending === pending) {
                bot.navigator.cancel()
                bot.walking.clear()
            }
            throw e
        }
    }

    /**
     * Attempts to make this bot interact with [target] using [option].
     *
     * The bot first uses the web-walker to reach an allowed stand, then sends the native interaction packet.
     * Door and crossing legs use a separate primitive to avoid recursively planning the same obstacle.
     *
     * The packet sent depends on the concrete type of [target]:
     * - [Player] targets use [PlayerClickMessageReader] handling.
     * - [Npc] targets use [NpcClickMessageReader] handling.
     * - [GameObject] targets use [ObjectClickMessageReader] handling.
     * - [GroundItem] targets use [GroundItemClickMessageReader] handling.
     *
     * NPC attacks return `true` only after a new attack against that NPC is recorded. Other interactions return
     * `true` once the bot is stationary and has reached the target according to [InteractionPolicy.STANDARD_SIZE], or
     * [InteractionPolicy.GROUND_ITEM_PICKUP_BIF] when picking up a ground item; their interface, item pickup, or other
     * post-interaction outcomes are not verified here.
     *
     * @param option The interaction option index to send.
     * @param target The entity to interact with, or `null` if no target is available.
     * @return `true` if the reach or NPC attack condition succeeds; `false` for a missing target, failed navigation,
     * or a condition timeout.
     * @throws IllegalStateException If [target] is an entity type that this handler does not know how to interact with.
     */
    suspend fun interact(option: Int, target: Entity?): Boolean = interact(option, target, local = false)

    /**
     * Rechecks script-specific permission throughout the web approach and before sending the click.
     * This prevents an assignment that expires during an approach from authorizing a stale attack.
     */
    suspend fun interact(option: Int, target: Entity?, allowed: () -> Boolean): Boolean =
        interact(option, target, local = false, allowed = allowed)

    /**
     * Runs a one-time prerequisite after reaching the target and rechecking permission, immediately before the
     * interaction packet is submitted. Repeated approach checks never invoke [beforeSubmit].
     */
    suspend fun interactBeforeSubmit(option: Int, target: Entity?, allowed: () -> Boolean,
                                    beforeSubmit: () -> Boolean): Boolean =
        interact(option, target, local = false, allowed = allowed, beforeSubmit = beforeSubmit)

    /**
     * Approaches with a content handler's native reach policy, such as a rope swing two tiles away.
     * The ordinary interaction packet still applies the server's registered policy and validation.
     */
    suspend fun interact(option: Int, target: Entity?, policy: InteractionPolicy, allowed: () -> Boolean): Boolean =
        interact(option, target, local = false, allowed = allowed, reachPolicy = policy)

    /**
     * Interacts with a target that takes the bot away, such as a portal, a boat or an agility obstacle. The bot no longer
     * reaches such a target once the click worked, so [done] decides that instead.
     *
     * @param policy The reach policy of the content handler, or `null` for the one [interactionPolicy] gives.
     * @param allowed Rechecked throughout the approach and before the click, but not after it.
     * @param done Whether the click did what it is for, given where the bot stood when it clicked. Checked every tick for
     * up to 10 seconds after the click.
     */
    suspend fun interactUntil(option: Int, target: Entity?, policy: InteractionPolicy? = null,
                              allowed: () -> Boolean = { true }, done: (Position) -> Boolean): Boolean =
        interact(option, target, local = false, allowed = allowed, reachPolicy = policy, done = done)

    private suspend fun interact(option: Int, target: Entity?, local: Boolean,
                                 allowed: () -> Boolean = { true }, reachPolicy: InteractionPolicy? = null,
                                 beforeSubmit: (() -> Boolean)? = null, done: ((Position) -> Boolean)? = null): Boolean {
        if (target == null || !allowed()) {
            return false
        }

        bot.log("Attempting interaction w/ ${target.type}=${
            when (target) {
                is LocalEntity -> target.id
                is GroundItem -> target.id
                is GameObject -> target.id
                is Npc -> target.id
                is Player -> target.username
                else -> ""
            }
        }")

        val policy = reachPolicy ?: interactionPolicy(option, target)
        val reached = if (local) approachLocally(target, policy) else approach(target, policy, canContinue = allowed)
        if (!reached) {
            bot.log(if (local) "Interaction failed: local approach did not reach the target."
                else "Interaction failed: web approach did not reach the target.")
            return false
        }
        if (!allowed() || beforeSubmit?.invoke() == false) return false
        val previousAttack = bot.combat.lastAttackSent
        val npcAttack = combatClick(option, target)
        val clickedFrom = bot.position
        var targetGone = false
        val cond = SuspendableCondition {
            val finished = if (done != null) {
                done(clickedFrom)
            } else if (npcAttack) {
                val attack = bot.combat.lastAttackSent
                attack != null && attack !== previousAttack && attack.victim === target
            } else {
                bot.walking.isEmpty && world.collisionManager.reached(bot, target, policy)
            }
            // A dead NPC is parked off-map until it respawns, so the wait would always time out.
            if (!finished && target is Npc && !target.isAlive) targetGone = true
            finished || targetGone
        }
        when (target) {
            is Player -> bot.output.sendPlayerInteraction(option, target)
            is Npc -> bot.output.sendNpcInteraction(option, target)
            is GameObject -> bot.output.sendObjectInteraction(option, target)
            is GroundItem -> bot.output.sendGroundItemInteraction(option, target)
            else -> throw IllegalStateException("This entity cannot be interacted with.")
        }

        if (cond.submit(10).await() && !targetGone) {
            bot.log("Interaction successful.")
            return true
        }

        bot.log(if (targetGone) "Interaction failed: the NPC died or despawned." else "Interaction failed.")
        return false
    }
}
