package game.bot.scripts

import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.webwalk.plan.BankAccess
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import api.predef.*
import com.google.gson.JsonObject
import engine.controllers.Controllers.inWilderness
import game.content.brimhavenArena.ArenaObstacles
import game.content.brimhavenArena.BrimhavenArena
import game.content.brimhavenArena.BrimhavenArena.paid
import game.content.sailing.Sailing
import game.player.item.consume.food.Food
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CompletableFuture

/**
 * Pays for one bounded arena visit and follows moving pillars through native clicks and walking traps.
 * Food and the fee come from owned supplies. Failed crossings use real recovery ropes; native handlers own
 * tickets, damage, experience and rewards. Owned banked tickets can join new earnings for the native larger XP
 * bundles or explicit wanted herb/hook supplies. Pauses retain admission and finish native actions, then leave on resume.
 *
 * @author lare96
 */
class BrimhavenArenaBotScript(bot: Bot, private val data: ArenaData = ArenaData()) : BotScript(bot) {
    companion object {
        fun eligible(bot: Bot): Boolean = ActionSafety.NON_COMBAT.allows(bot) &&
            bot.state == EntityState.ACTIVE && bot.isAlive && !bot.inWilderness() &&
            bot.controllers.primary.javaClass == PlayerController::class.java && !bot.overlays.hasWindow() &&
            (BrimhavenArena.inside(bot.position) && BrimhavenArena.session(bot) != null ||
                BrimhavenArena.session(bot) == null && bot.health >= 10 &&
                bot.inventory.computeAmountForId(995).toLong() + bot.bank.computeAmountForId(995) >= coins(bot) &&
                (bot.inventory.asSequence() + bot.bank.asSequence()).filterNotNull().any {
                    (Food.ID_TO_FOOD[it.id]?.heal ?: 0) >= 6
                })

        /**
         * Izzy's entrance fee and the ship fare for visitors travelling to Brimhaven.
         */
        private fun coins(bot: Bot): Int = (if (bot.paid) 0 else 200) + (if (bot.isEventBot) 0 else Sailing.FARE)

        /**
         * Chooses the largest affordable native experience bundle, including saved tickets from earlier visits.
         */
        internal fun reward(tickets: Int): BrimhavenArena.Reward? = when {
            tickets >= 1000 -> BrimhavenArena.Reward.XP_THOUSAND
            tickets >= 100 -> BrimhavenArena.Reward.XP_HUNDRED
            tickets >= 25 -> BrimhavenArena.Reward.XP_TWENTY_FIVE
            tickets >= 10 -> BrimhavenArena.Reward.XP_TEN
            tickets > 0 -> BrimhavenArena.Reward.XP_ONE
            else -> null
        }

        /**
         * Explicit wanted-stock targets can turn owned tickets into herbs or the native pirate hook. No supply goal
         * is invented, and full inventories fall back to an experience reward that requires no free output slot.
         */
        internal fun reward(bot: Bot, tickets: Int): BrimhavenArena.Reward? =
            BrimhavenArena.Reward.entries.filter { option ->
                option.item >= 0 && option.cost <= tickets &&
                    (bot.preferences.getWantedItem(option.item)?.target() ?: 0) > bot.itemTracker.count(option.item) &&
                    (bot.inventory.hasSpaceFor(Item(option.item)) ||
                        bot.inventory.computeAmountForId(BrimhavenArena.TICKET) == option.cost)
            }.maxByOrNull { it.cost } ?: reward(tickets)

        /**
         * A visit can save toward an owned-ticket reward instead of immediately exhausting every small batch.
         * Capable bots prefer the source's best XP-per-ticket bundle; other personalities retain shorter goals.
         */
        private fun rewardGoal(bot: Bot): BrimhavenArena.Reward =
            BrimhavenArena.Reward.entries.filter { it.item >= 0 &&
                (bot.preferences.getWantedItem(it.item)?.target() ?: 0) > bot.itemTracker.count(it.item)
            }.maxByOrNull { it.cost } ?: when {
                bot.personality.isIntelligent || bot.personality.isDextrous -> BrimhavenArena.Reward.XP_THOUSAND
                bot.personality.isDumb -> BrimhavenArena.Reward.XP_ONE
                else -> listOf(BrimhavenArena.Reward.XP_TEN, BrimhavenArena.Reward.XP_TWENTY_FIVE,
                    BrimhavenArena.Reward.XP_HUNDRED).random()
            }
    }

    /**
     * Keeps admission attempts, elapsed budgets and earned-ticket accounting across saves and pauses.
     *
     * @author lare96
     */
    class ArenaData : BotScriptData() {
        var attempted = false
        var entered = false
        var leaving = false
        var deadline = System.currentTimeMillis() + 900_000
        var lastTag = System.currentTimeMillis()
        var failures = 0
        var initialTickets = 0
        var rewardGoal = ""
        override fun load(data: JsonObject) {
            attempted = data.get("attempted").asBoolean
            entered = data.get("entered").asBoolean
            leaving = data.get("leaving").asBoolean
            deadline = data.get("deadline").asLong
            lastTag = data.get("lastTag").asLong
            failures = data.get("failures").asInt
            initialTickets = data.get("initialTickets").asInt
            rewardGoal = data.get("rewardGoal")?.asString ?: ""
        }
        override fun save(data: JsonObject) {
            data.addProperty("attempted", attempted); data.addProperty("entered", entered)
            data.addProperty("leaving", leaving); data.addProperty("deadline", deadline)
            data.addProperty("lastTag", lastTag); data.addProperty("failures", failures)
            data.addProperty("initialTickets", initialTickets)
            data.addProperty("rewardGoal", rewardGoal)
        }
    }

    private var ownedSession: BrimhavenArena.Session? = null
    private var navigation: CompletableFuture<NavigationResult>? = null
    private var ownedRewards: BrimhavenArena.Rewards? = null
    override val allowsCombatResponse = false
    override fun allowsLoot(item: GroundItem) = false

    private fun live(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive && !bot.combat.inCombat() &&
        bot.controllers.primary.javaClass == PlayerController::class.java
    private fun settled(): Boolean = !bot.isLocked && bot.actions.size(ActionType.STRONG) == 0 && bot.walking.isEmpty
    private fun visiting(): Boolean = live() && ownedSession != null && BrimhavenArena.session(bot) === ownedSession &&
        BrimhavenArena.inside(bot.position) && System.currentTimeMillis() < data.deadline + 120_000
    private fun objects(plane: Int) = world.locator.findObjects(BrimhavenArena.tile(31, 31, plane), 33) {
        it.state == EntityState.ACTIVE && BrimhavenArena.inside(it.position) && it.position.z == plane
    }

    /**
     * Waits on observed native state with a real deadline and cooperative cancellation.
     */
    private suspend fun await(timeout: Long = 20_000, condition: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !condition()) delay(100)
        live() && condition()
    } == true

    override suspend fun init(resumed: Boolean): Boolean {
        if (!live() || System.currentTimeMillis() >= data.deadline + 120_000) return true
        if (BrimhavenArena.inside(bot.position)) {
            val current = BrimhavenArena.session(bot) ?: return true
            if (ownedSession != null && current !== ownedSession) return true
            ownedSession = current
            if (!data.entered) data.initialTickets = bot.inventory.computeAmountForId(BrimhavenArena.TICKET)
            data.attempted = true; data.entered = true
            return false
        }
        if (data.entered && data.leaving && bot.position.isWithinDistance(BrimhavenArena.ENTRANCE, 16)) return false
        if (data.attempted || System.currentTimeMillis() >= data.deadline || !eligible(bot)) return true
        data.attempted = true
        if (!bot.isEventBot && data.rewardGoal.isEmpty()) data.rewardGoal = rewardGoal(bot).name
        return withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (!bot.isEventBot && !prepareVisit()) return@withTimeoutOrNull true
            if (!live() || System.currentTimeMillis() >= data.deadline) return@withTimeoutOrNull true
            if (!bot.paid) {
                val clerk = world.locator.findNpcs(BrimhavenArena.ENTRANCE, 16) { it.id == 437 }.firstOrNull()
                    ?: return@withTimeoutOrNull true
                // Option 2 is Izzy's "Pay".
                if (!handler.interactions.interact(2, clerk) { live() && !BrimhavenArena.inside(bot.position) } ||
                    !await { bot.paid }) return@withTimeoutOrNull true
            }
            data.initialTickets = bot.inventory.computeAmountForId(BrimhavenArena.TICKET)
            val ladder = world.locator.findObjects(Position(2809, 3194), 0) { it.id == 3617 }.firstOrNull()
                ?: return@withTimeoutOrNull true
            handler.interactions.interact(1, ladder) { live() && bot.paid && System.currentTimeMillis() < data.deadline }
            if (!await { settled() && BrimhavenArena.session(bot) != null }) return@withTimeoutOrNull true
            ownedSession = BrimhavenArena.session(bot)
            data.entered = true; data.lastTag = System.currentTimeMillis()
            false
        } ?: true
    }

    private suspend fun prepareVisit(): Boolean {
        fun owned(id: Int) = bot.bank.computeAmountForId(id) + bot.inventory.computeAmountForId(id)
        // As much of the fare as the bot owns, and every saved ticket.
        if (owned(995) == 0) return false
        val items = listOf(Item(995, minOf(coins(bot), owned(995)))) +
            listOfNotNull(owned(BrimhavenArena.TICKET).takeIf { it > 0 }?.let { Item(BrimhavenArena.TICKET, it) })
        return BankFetch.fetch(bot, BankFetch.Route.OrHome) {
            take(items)
            food(12, minimumHeal = 6, orAny = false)
            bankRest()
        }.fetched &&
            handler.webWalkTo(BrimhavenArena.ENTRANCE, bank = BankAccess.NONE)
    }

    /**
     * Local collision navigation keeps each planned crossing on its own platform and never uses a teleport.
     * Only this request may be cancelled; native agility movement and another script's navigation are preserved.
     */
    private suspend fun walk(tile: Position, allowed: () -> Boolean): Boolean {
        if (!visiting() || !settled() || !allowed()) return false
        if (bot.position == tile) return true
        return follow(bot.navigator.navigate(tile, true), allowed) { bot.position == tile }
    }

    /**
     * Walks beside a pillar, the exit ladder or a pit rope before it is clicked. A click's own approach plans with the
     * web walker, which has no routes on the platforms or in the pit.
     */
    private suspend fun walk(target: GameObject, allowed: () -> Boolean = { true }): Boolean {
        if (!visiting() || !settled() || !allowed()) return false
        if (beside(target)) return true
        return follow(bot.navigator.navigate(target, true), allowed) { beside(target) }
    }

    private fun beside(target: GameObject) = world.collisionManager.reached(bot, target, InteractionPolicy.STANDARD_SIZE)

    private suspend fun follow(pending: CompletableFuture<NavigationResult>, allowed: () -> Boolean,
                               arrived: () -> Boolean): Boolean {
        navigation = pending
        return try {
            withTimeoutOrNull(15_000) {
                while (!pending.isDone && visiting() && !bot.isLocked && allowed()) delay(100)
                arrived() && settled() && allowed()
            } == true
        } finally {
            if (navigation === pending) {
                if (bot.navigator.currentPending === pending) { bot.navigator.cancel(); bot.walking.clear() }
                navigation = null
            }
        }
    }

    /**
     * Executes one edge and checks the actual landing, including native falls and trap knockbacks.
     */
    internal suspend fun cross(edge: BrimhavenArenaRoute.Crossing, goal: Int): Boolean {
        fun permitted() = visiting() && (data.leaving || BrimhavenArena.targetIndex == goal)
        if (!walk(edge.start, ::permitted) || !permitted()) return false
        if (edge.obj != null) {
            handler.interactions.interact(1, edge.obj, ArenaObstacles.policy(edge.obj)) { permitted() && settled() }
        } else walk(edge.trigger, ::permitted)
        await(30_000) { !visiting() || settled() && (bot.position != edge.start || !permitted()) }
        return visiting() && settled() && (bot.position == edge.end || bot.z == 0)
    }

    internal suspend fun recover(): Boolean {
        if (!visiting() || bot.z != 0) return false
        val ropes = objects(0).filter { it.id == 3610 }.sortedBy { it.position.computeLongestDistance(bot.position) }
        for (rope in ropes.take(3)) {
            val landing = rope.position.translate(0, 0, 3)
            walk(rope) { bot.z == 0 }
            handler.interactions.interact(1, rope) { visiting() && settled() && bot.z == 0 }
            if (await(10_000) { !visiting() || settled() && bot.z == 3 }) return visiting() && bot.position == landing
            if (!visiting()) return false
        }
        return false
    }

    override suspend fun run(): Boolean {
        if (!live() || System.currentTimeMillis() >= data.deadline + 120_000 || data.failures >= 5) return true
        if (!BrimhavenArena.inside(bot.position)) return bot.isEventBot || redeem()
        if (!visiting()) return true
        if (!settled()) { delay(100); return false }
        val earned = bot.inventory.computeAmountForId(BrimhavenArena.TICKET) - data.initialTickets
        if (System.currentTimeMillis() >= data.deadline || System.currentTimeMillis() - data.lastTag >= 180_000 ||
            earned >= 10 || !handler.inventory.hasAnyFood()) data.leaving = true
        if (bot.health <= maxOf(6, bot.totalHealth / 2)) {
            if (!handler.inventory.eatAnyFood()) return true
            return false
        }
        if (bot.z == 0) return record(recover())
        val from = BrimhavenArenaRoute.platform(bot.position) ?: return record(false)
        val goal = if (data.leaving) 24 else BrimhavenArena.targetIndex
        if (from == goal) {
            if (data.leaving) {
                val ladder = objects(3).firstOrNull { it.id == 3618 } ?: return record(false)
                walk(ladder)
                handler.interactions.interact(1, ladder) { visiting() && settled() }
                return record(await { !BrimhavenArena.inside(bot.position) && settled() })
            }
            val session = ownedSession!!
            if (session.tagged) { delay(600); return false }
            val pillar = objects(3).firstOrNull { it.id in setOf(3608, 3581) && it.position == BrimhavenArena.target }
                ?: return record(false)
            walk(pillar) { BrimhavenArena.targetIndex == goal }
            handler.interactions.interact(1, pillar) { visiting() && settled() && BrimhavenArena.targetIndex == goal }
            val tagged = await(5_000) { session.tagged || BrimhavenArena.targetIndex != goal || !visiting() }
            if (session.tagged) data.lastTag = System.currentTimeMillis()
            return record(tagged)
        }
        val edges = BrimhavenArenaRoute.crossings(bot, objects(3))
        val edge = BrimhavenArenaRoute.path(from, goal, edges)?.firstOrNull() ?: return record(false)
        val crossed = cross(edge, goal)
        return record(crossed || !data.leaving && BrimhavenArena.targetIndex != goal)
    }

    private suspend fun record(success: Boolean): Boolean {
        data.failures = if (success) 0 else data.failures + 1
        if (!data.leaving && data.failures >= 3) { data.leaving = true; data.failures = 0 }
        if (!success) delay(600)
        return data.failures >= 5
    }

    /**
     * Spends genuinely owned carried tickets through Jackie's native reward buttons, verifying the exact deduction.
     */
    private suspend fun redeem(): Boolean {
        if (!data.entered || !data.leaving || BrimhavenArena.session(bot) != null ||
            !bot.position.isWithinDistance(BrimhavenArena.ENTRANCE, 16)) return true
        val tickets = bot.inventory.computeAmountForId(BrimhavenArena.TICKET)
        val goal = BrimhavenArena.Reward.entries.firstOrNull { it.name == data.rewardGoal }
        if (goal != null && tickets < goal.cost) return true
        val reward = reward(bot, tickets) ?: return true
        if (ownedRewards == null || bot.overlays.getOverlay(BrimhavenArena.Rewards::class.java) !== ownedRewards) {
            val trader = world.locator.findNpcs(BrimhavenArena.ENTRANCE, 16) { it.id == 1055 }.firstOrNull() ?: return true
            handler.interactions.interact(1, trader) { live() && settled() && !BrimhavenArena.inside(bot.position) }
            if (!await(5_000) { bot.overlays.getOverlay(BrimhavenArena.Rewards::class.java) != null }) return true
            ownedRewards = bot.overlays.getOverlay(BrimhavenArena.Rewards::class.java)
        }
        val before = bot.inventory.computeAmountForId(BrimhavenArena.TICKET)
        if (!handler.widgets.clickButton(8292, reward.buttons.first())) return true
        return !await(5_000) { bot.inventory.computeAmountForId(BrimhavenArena.TICKET) == before - reward.cost }
    }

    override fun paused() {
        data.attempted = true
        data.leaving = true
        cancelNavigation()
    }

    private fun cancelNavigation() {
        navigation?.let { if (bot.navigator.currentPending === it) { bot.navigator.cancel(); bot.walking.clear() } }
        navigation = null
    }

    override suspend fun finish() {
        cancelNavigation()
        if (ownedRewards != null && bot.overlays.getOverlay(BrimhavenArena.Rewards::class.java) === ownedRewards)
            bot.overlays.closeWindows()
    }

    override fun snapshot() = ArenaData().also {
        it.attempted = data.attempted; it.entered = data.entered; it.leaving = data.leaving
        it.deadline = data.deadline; it.lastTag = data.lastTag; it.failures = data.failures
        it.initialTickets = data.initialTickets
        it.rewardGoal = data.rewardGoal
    }
}
