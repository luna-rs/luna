package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.delay
import api.bot.Suspendable.waitFor
import api.bot.action.SUPPLY_TRIP_TIMEOUT
import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.script.OUTING_TRIP_TIMEOUT
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.controllers.Controllers.inWilderness
import game.content.fishingTrawler.FishingTrawler
import game.content.fishingTrawler.FishingTrawler.catchRolls
import game.content.fishingTrawler.FishingTrawler.unclaimedCatch
import game.content.fishingTrawler.TrawlerCatchInterface
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Obtains missing supplies for one trawler trip, repairing visible damage and bailing the hold.
 * Interrupted trips are abandoned without a reward; persisted catches remain available at the net.
 *
 * @author lare96
 */
class FishingTrawlerBotScript(bot: Bot, private var boarded: Boolean = false,
                              private val deadline: Long = System.currentTimeMillis() + 2_700_000,
                              private val eventCanStart: (() -> Boolean)? = null) : BotScript(bot) {
    companion object {
        // The cache stores both pier objects on plane 1, though the pier is walked on plane 0.
        private val GANGPLANK = Position(2675, 3170, 1)
        private val REWARD_NET = Position(2666, 3167, 1)
        private var Bot.supplyRetryAt by Attr.long()

        private fun owned(bot: Bot, id: Int): Long = bot.inventory.computeAmountForId(id).toLong() +
            bot.bank.computeAmountForId(id)

        /**
         * Replenishes the existing withdrawal reserves before a voyage.
         * A filled bailing bucket is reusable and must not create a second empty-bucket purchase.
         */
        internal fun missingSupplies(bot: Bot): Map<Int, Int> {
            val targets = linkedMapOf(583 to 1, 954 to 20, 1941 to 200)
            if (owned(bot, 585) > 0) targets.remove(583)
            return targets.filter { (id, amount) -> owned(bot, id) < amount }
        }

        fun eligible(bot: Bot): Boolean {
            if (!ActionSafety.NON_COMBAT.allows(bot) || bot.inWilderness() || bot.fishing.level < 15) return false
            if (bot.catchRolls > 0 || bot.unclaimedCatch.isNotEmpty()) return true
            return supplies(bot) != null ||
                bot.supplyRetryAt <= System.currentTimeMillis() && owned(bot, 995) > 0
        }

        /**
         * Reserves owned supplies across both containers, leaving room for the bucket and catch.
         */
        internal fun supplies(bot: Bot): List<Item>? {
            val paste = owned(bot, 1941).coerceAtMost(200).toInt()
            val ropes = owned(bot, 954).coerceAtMost(20).toInt()
            val bucket = when {
                owned(bot, 583) > 0 -> 583
                owned(bot, 585) > 0 -> 585
                else -> return null
            }
            if (paste <= 0 || ropes <= 0) return null
            return listOf(Item(1941, paste), Item(954, ropes), Item(bucket))
        }
    }
    /**
     * Records whether the one-shot voyage was already attempted.
     *
     * @author lare96
     */
    class VoyageData : BotScriptData() {
        var boarded = false
        var deadline = 0L
        override fun load(data: JsonObject) {
            boarded = data.get("boarded").asBoolean
            deadline = data.get("deadline").asLong
        }
        override fun save(data: JsonObject) {
            data.addProperty("boarded", boarded)
            data.addProperty("deadline", deadline)
        }
    }

    constructor(bot: Bot, data: VoyageData) : this(bot, data.boarded, data.deadline)

    /**
     * Obtains the missing kit through ordinary wanted-item acquisition, allowing one supply trip for each item.
     * Partial purchases stay owned, and a failed attempt backs off before another fresh voyage is offered.
     */
    internal suspend fun prepareSupplies(): Boolean {
        if (!isActionSafe() || bot.inWilderness() || bot.fishing.level < 15 ||
            System.currentTimeMillis() >= deadline) return false
        val missing = missingSupplies(bot)
        if (missing.isEmpty()) return true
        val budget = minOf((SUPPLY_TRIP_TIMEOUT * missing.size).inWholeMilliseconds, deadline - System.currentTimeMillis())
        withTimeoutOrNull(budget) {
            for ((id, amount) in missing) {
                if (!isActionSafe() || System.currentTimeMillis() >= deadline) break
                handler.shop.obtainWantedItem(id, amount)
            }
        }
        val ready = System.currentTimeMillis() < deadline && isActionSafe() && supplies(bot) != null
        if (!ready) bot.supplyRetryAt = System.currentTimeMillis() + 300_000L
        return ready
    }

    override suspend fun init(resumed: Boolean): Boolean {
        if (!isActionSafe()) return true
        if (System.currentTimeMillis() >= deadline) return true
        if (eventCanStart != null) return eventCanStart?.invoke() == false
        if (boarded && bot.catchRolls <= 0 && bot.unclaimedCatch.isEmpty()) return true
        if (bot.fishing.level < 15) return true
        if (bot.inWilderness()) return true
        if (bot.catchRolls <= 0 && bot.unclaimedCatch.isEmpty() && !prepareSupplies()) return true
        // Shopping has its own budget; it must not consume the existing banking, travel and boarding allowance.
        val boardingBudget = minOf(OUTING_TRIP_TIMEOUT.inWholeMilliseconds, deadline - System.currentTimeMillis())
        if (boardingBudget <= 0L) return true
        return withTimeoutOrNull(boardingBudget) {
            if (bot.catchRolls > 0 || bot.unclaimedCatch.isNotEmpty()) {
                return@withTimeoutOrNull !handler.webWalkTo(FishingTrawler.DOCK, radius = 3)
            }
            val supplies = supplies(bot) ?: return@withTimeoutOrNull true
            if (!BankFetch.fetch(bot, BankFetch.Route.OrHome) { take(supplies); bankRest() }.fetched ||
                !handler.webWalkTo(FishingTrawler.DOCK, radius = 3)) return@withTimeoutOrNull true
            if (bot.inventory.contains(585)) {
                if (!handler.inventory.clickItem(1, 585) ||
                    !waitFor(5.seconds) { bot.inventory.contains(583) }) return@withTimeoutOrNull true
            }
            if (bot.catchRolls > 0 || bot.unclaimedCatch.isNotEmpty()) return@withTimeoutOrNull false
            val plank = world.objects.findAll(GANGPLANK).filter { it.id == 2178 }.findFirst().orElse(null)
                ?: return@withTimeoutOrNull true
            boarded = true
            // Boarding moves the bot away from the plank, so being at sea is the acknowledgement.
            if (!handler.interactions.approach(plank) || !bot.output.sendObjectInteraction(1, plank))
                return@withTimeoutOrNull true
            !waitFor(90.seconds) { FishingTrawler.atSea(bot.position) && !bot.isLocked }
        } ?: true
    }

    override suspend fun run(): Boolean {
        if (eventCanStart != null && !boarded) {
            if (eventCanStart?.invoke() == false) return true
            if (FishingTrawler.acceptingPassengers()) {
                FishingTrawler.board(bot)
                boarded = FishingTrawler.waitingToSail(bot)
                if (!boarded) return true
            }
            delay(2.seconds)
            return false
        }
        if (eventCanStart != null && FishingTrawler.waitingToSail(bot)) {
            if (eventCanStart?.invoke() == false) return true
            delay(2.seconds)
            return false
        }
        if (!isActionSafe()) return true
        if (System.currentTimeMillis() >= deadline) return true
        if (FishingTrawler.inWreck(bot.position)) {
            val barrel = world.locator.findObjects(bot.position, 20) { it.id == 2159 || it.id == 2160 }.firstOrNull()
                ?: return true
            withTimeoutOrNull(15_000) { handler.interactions.interact(1, barrel) }
            return true
        }
        if (!FishingTrawler.atSea(bot.position)) {
            if (bot.catchRolls <= 0 && bot.unclaimedCatch.isEmpty()) return true
            return withTimeoutOrNull(OUTING_TRIP_TIMEOUT) {
                if (bot.inventory.isFull) {
                    if (!BankFetch.depositAll(bot).fetched) return@withTimeoutOrNull true
                }
                if (!handler.webWalkTo(FishingTrawler.DOCK, radius = 3)) return@withTimeoutOrNull true
                val net = world.objects.findAll(REWARD_NET).filter { it.id == 2166 }.findFirst().orElse(null)
                    ?: return@withTimeoutOrNull true
                if (!handler.interactions.interact(1, net)) return@withTimeoutOrNull true
                delay(2.seconds)
                while (!bot.inventory.isFull && TrawlerCatchInterface::class in bot.overlays) {
                    val item = FishingTrawler.catchItems(bot).firstOrNull() ?: break
                    val before = bot.unclaimedCatch.size
                    if (!bot.output.sendItemWidgetClick(2, 0, 4640, item.id) ||
                        !waitFor(5.seconds) { bot.unclaimedCatch.size < before }) return@withTimeoutOrNull true
                }
                handler.widgets.clickCloseInterface()
                bot.catchRolls <= 0 && bot.unclaimedCatch.isEmpty()
            } ?: true
        }
        if (!handler.widgets.clickCloseInterface()) return true
        val objects = world.locator.findObjects(bot.position, 20) { true }
        val leak = objects.filter { it.id == 2167 }.minByOrNull { it.position.computeLongestDistance(bot.position) }
        val net = objects.filter { it.id == 2172 || it.id == 2173 }.minByOrNull { it.position.computeLongestDistance(bot.position) }
        when {
            bot.inventory.contains(585) -> handler.inventory.clickItem(1, 585)
            bot.position.z == 0 && FishingTrawler.waterLevel(bot) >= 80 && bot.inventory.contains(583) ->
                handler.inventory.clickItem(1, 583)
            leak != null && bot.inventory.contains(1941) -> withTimeoutOrNull(10_000) { handler.interactions.interact(1, leak) }
            bot.position.z == 0 && FishingTrawler.flooded(bot) && FishingTrawler.waterLevel(bot) > 0 && bot.inventory.contains(583) ->
                handler.inventory.clickItem(1, 583)
            net != null && bot.inventory.contains(954) -> withTimeoutOrNull(10_000) { handler.interactions.interact(1, net) }
            else -> {
                val ladderId = if (bot.position.z == 0) 2174 else 2175
                objects.firstOrNull { it.id == ladderId }?.let {
                    withTimeoutOrNull(10_000) { handler.interactions.interact(1, it) }
                }
            }
        }
        delay(2.seconds)
        return false
    }

    override fun paused() {
        FishingTrawler.abandon(bot)
        bot.navigator.cancel()
        bot.walking.clear()
    }

    override fun allowsLoot(item: GroundItem): Boolean = false

    override suspend fun finish() { paused() }

    override fun snapshot() = VoyageData().also { it.boarded = boarded; it.deadline = deadline }
}
