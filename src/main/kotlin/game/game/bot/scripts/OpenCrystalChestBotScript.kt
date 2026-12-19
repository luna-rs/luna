package game.bot.scripts

import api.attr.Attr
import api.bot.Suspendable.waitFor
import api.bot.action.BotSupplyPurchase

import api.bot.bank.BankFetch
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.ProfitGatheringGoal
import api.bot.webwalk.plan.BankAccess
import api.predef.world
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import engine.bot.coordinator.GoldAcquisitionCoordinator
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.MakeCrystalKeyBotScript.Companion.LOOP_HALF
import game.bot.scripts.MakeCrystalKeyBotScript.Companion.TOOTH_HALF

import game.content.crystalChest.CrystalChestDropTable
import game.content.crystalChest.OpenCrystalChestAction
import io.luna.game.action.ActionType
import io.luna.game.model.Position
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Assembles owned halves and opens crystal keys at a loaded chest through native player actions.
 * Profit outings may purchase a finite lot at a profitable quote and liquidate the resulting surplus.
 *
 * @author lare96
 */
class OpenCrystalChestBotScript(
    bot: Bot,
    val chestPosition: Position,
    duration: Duration
) : BotScript(bot) {
    companion object {
        const val CHEST = 172
        const val KEY = MakeCrystalKeyBotScript.KEY
        private const val MAX_FAILURES = 3
        private const val MAX_TRIP = 16
        private var Bot.chestRetryAt by Attr.long()

        private val chestPositions by lazy {
            world.objects.filter { it.id == CHEST }.map { it.position }
        }

        private fun nearestChest(bot: Bot) =
            chestPositions.minByOrNull { it.computeLongestDistance(bot.position) }

        private fun owned(bot: Bot, id: Int) = ProfitGatheringGoal.physical(bot, id)

        private fun pairs(bot: Bot) = minOf(owned(bot, TOOTH_HALF), owned(bot, LOOP_HALF))

        /** Selects the complete owned-key activity, including any matched halves. */
        internal fun selectOwned(bot: Bot, duration: Duration,
                                 maximum: Int = Int.MAX_VALUE): OpenCrystalChestBotScript? {
            if (maximum < 1) return null
            if (owned(bot, KEY) == 0L && pairs(bot) == 0L) return null
            val chest = nearestChest(bot) ?: return null
            return OpenCrystalChestBotScript(bot, chest, duration).also { it.remaining = maximum }
        }

        /** Selects positive expected-value work using real purchase ceilings and a finite coin allowance. */
        internal fun selectProfit(bot: Bot, duration: Duration): OpenCrystalChestBotScript? {
            if (!ActionSafety.NON_COMBAT.allows(bot) || bot.inWilderness() || duration <= Duration.ZERO) return null
            val chest = nearestChest(bot) ?: return null
            val keys = owned(bot, KEY)
            val pairs = pairs(bot)
            val budget = CrystalChestProfit.allowance(bot)
            val ownedOpenings = if (keys > 0L) CrystalChestProfit.profitableOpenings(bot, KEY,
                minOf(keys, CrystalChestProfit.MAX_OPENINGS.toLong()).toInt())
                else CrystalChestProfit.profitableOpenings(bot, TOOTH_HALF,
                    minOf(pairs, CrystalChestProfit.MAX_OPENINGS.toLong()).toInt())
            val canOpen = ownedOpenings > 0
            if (!canOpen) {
                if (keys > 0L || pairs > 0L || bot.chestRetryAt > System.currentTimeMillis()) return null
                bot.chestRetryAt = System.currentTimeMillis() + 5.minutes.inWholeMilliseconds
                if (CrystalChestProfit.purchase(bot, CrystalChestProfit.MAX_OPENINGS, budget, emptySet(), emptyMap()) == null)
                    return null
            }
            // Avoid repeatedly polling unchanged supply after an unsuccessful outing.
            bot.chestRetryAt = System.currentTimeMillis() + 10.minutes.inWholeMilliseconds
            return OpenCrystalChestBotScript(bot, chest, duration).also {
                it.forProfit = true
                it.remaining = if (keys > 0L) ownedOpenings else CrystalChestProfit.MAX_OPENINGS
                it.coinsLeft = budget
                CrystalChestDropTable.expectedRewards(bot).keys.forEach { id ->
                    it.openingStock[id] = owned(bot, id)
                }
            }
        }

        /**
         * Persistent destination, acquisition allowance, retry state and remaining work.
         *
         * @author lare96
         */
        class ChestData : BotScriptData() {
            var position = Position(0, 0)
            var duration = Duration.ZERO
            var deadlineAt = 0L
            var failures = 0
            var forProfit = false
            var remaining = Int.MAX_VALUE
            var coinsLeft = 0L
            var opened = 0
            var assemblyBefore = -1L
            var pendingId = -1
            var pendingStock = 0L
            var pendingPrice = 0L
            var failedPurchases: Set<Int> = emptySet()
            var paidPrices: Map<Int, Long> = emptyMap()
            var openingStock: Map<Int, Long> = emptyMap()

            override fun load(data: JsonObject) {
                position = Position(data.get("x").asInt, data.get("y").asInt, data.get("z").asInt)
                duration = data.get("duration").asLong.milliseconds
                deadlineAt = data.get("deadline_at")?.asLong ?: 0L
                failures = data.get("failures")?.asInt ?: 0
                forProfit = data.get("for_profit")?.asBoolean ?: false
                remaining = data.get("remaining")?.asInt ?: Int.MAX_VALUE
                coinsLeft = data.get("coins_left")?.asLong ?: 0L
                opened = data.get("opened")?.asInt ?: 0
                assemblyBefore = data.get("assembly_before")?.asLong ?: -1L
                pendingId = data.get("pending_id")?.asInt ?: -1
                pendingStock = data.get("pending_stock")?.asLong ?: 0L
                pendingPrice = data.get("pending_price")?.asLong ?: 0L
                failedPurchases = data.getAsJsonArray("failed_purchases")?.map { it.asInt }?.toSet().orEmpty()
                paidPrices = data.getAsJsonObject("paid_prices")?.entrySet()
                    ?.associate { it.key.toInt() to it.value.asLong }.orEmpty()
                openingStock = data.getAsJsonObject("opening_stock")?.entrySet()
                    ?.associate { it.key.toInt() to it.value.asLong }.orEmpty()
            }

            override fun save(data: JsonObject) {
                data.addProperty("x", position.x)
                data.addProperty("y", position.y)
                data.addProperty("z", position.z)
                data.addProperty("duration", duration.inWholeMilliseconds)
                data.addProperty("deadline_at", deadlineAt)
                data.addProperty("failures", failures)
                data.addProperty("for_profit", forProfit)
                data.addProperty("remaining", remaining)
                data.addProperty("coins_left", coinsLeft)
                data.addProperty("opened", opened)
                data.addProperty("assembly_before", assemblyBefore)
                data.addProperty("pending_id", pendingId)
                data.addProperty("pending_stock", pendingStock)
                data.addProperty("pending_price", pendingPrice)
                data.add("failed_purchases", JsonArray().also { array -> failedPurchases.forEach(array::add) })
                data.add("paid_prices", JsonObject().also { prices ->
                    paidPrices.forEach { (id, price) -> prices.addProperty(id.toString(), price) }
                })
                data.add("opening_stock", JsonObject().also { stock ->
                    openingStock.forEach { (id, amount) -> stock.addProperty(id.toString(), amount) }
                })
            }
        }
    }

    private var deadline = System.currentTimeMillis() + duration.inWholeMilliseconds
    private var failures = 0
    private var forProfit = false
    private var remaining = Int.MAX_VALUE
    private var coinsLeft = 0L
    private var opened = 0
    private var assemblyBefore = -1L
    private var pendingId = -1
    private var pendingStock = 0L
    private var pendingPrice = 0L
    private val failedPurchases = HashSet<Int>()
    private val paidPrices = HashMap<Int, Long>()
    private val openingStock = HashMap<Int, Long>()
    private var keyBefore = -1

    override val allowsPaidTravel = false

    override fun allowsLoot(item: GroundItem) = false

    constructor(bot: Bot, data: ChestData) : this(bot, data.position, data.duration) {
        if (data.deadlineAt > 0L) deadline = minOf(deadline, data.deadlineAt)
        failures = data.failures
        forProfit = data.forProfit
        remaining = data.remaining
        coinsLeft = data.coinsLeft
        opened = data.opened
        assemblyBefore = data.assemblyBefore
        pendingId = data.pendingId
        pendingStock = data.pendingStock
        pendingPrice = data.pendingPrice
        failedPurchases.addAll(data.failedPurchases)
        paidPrices.putAll(data.paidPrices)
        openingStock.putAll(data.openingStock)
    }

    private fun owned(id: Int) = owned(bot, id)

    private fun live() = System.currentTimeMillis() < deadline && !bot.inWilderness() && isActionSafe()

    private fun hasRewardSpace() = bot.inventory.computeRemainingSize() + 1 >=
        CrystalChestDropTable.maximumRewardSlots(bot)

    override suspend fun run(): Boolean {
        if (pendingId >= 0) {
            if (owned(pendingId) > pendingStock) paidPrices.merge(pendingId, pendingPrice, ::maxOf)
            else failedPurchases += pendingId
            pendingId = -1
        }
        if (assemblyBefore >= 0L) {
            if (owned(KEY) > assemblyBefore) failures = 0 else failures++
            assemblyBefore = -1L
        }
        if (failures >= MAX_FAILURES || remaining <= 0 || System.currentTimeMillis() >= deadline) {
            bankRewards()
            return true
        }
        if (!live() || bot.actions.size(ActionType.WEAK) > 0) return false
        if (owned(KEY) == 0L) {
            val pairs = minOf(pairs(bot), remaining.toLong(), CrystalChestProfit.MAX_OPENINGS.toLong()).toInt()
            val amount = if (forProfit)
                CrystalChestProfit.profitableOpenings(bot, TOOTH_HALF, pairs, paidPrices) else pairs
            if (amount > 0) {
                val plan = ProductionPlan(MakeCrystalKeyBotScript.recipe, false, amount, 0L,
                    mapOf(TOOTH_HALF to 1L, LOOP_HALF to 1L), deadline, allowAcquisition = false,
                    mode = ProductionMode.PRODUCTION)
                assemblyBefore = 0L
                bot.scriptStack.pushHead(MakeCrystalKeyBotScript(bot, (deadline - System.currentTimeMillis()).milliseconds)
                    .planProduction(plan))
                return false
            }
            if (forProfit && acquire()) return false
            bankRewards()
            return true
        }
        val success = try {
            withTimeoutOrNull(minOf(300_000L, (deadline - System.currentTimeMillis()).coerceAtLeast(1L))) {
                openOne()
            } == true
        } finally {
            if (keyBefore >= 0) finishOpening()
        }
        if (success) failures = 0 else if (isActionSafe()) failures++
        return false
    }

    private suspend fun acquire(): Boolean {
        val purchase = CrystalChestProfit.purchase(bot, remaining, minOf(coinsLeft, CrystalChestProfit.allowance(bot)),
            failedPurchases, paidPrices) ?: return false
        val id = purchase.id
        val before = owned(id)
        if (before + purchase.amount > Int.MAX_VALUE) return false
        // Charge the maximum possible payment before a purchase or child trade can suspend.
        coinsLeft -= purchase.coins
        pendingId = id
        pendingStock = before
        pendingPrice = purchase.unitPrice
        withTimeoutOrNull((deadline - System.currentTimeMillis()).coerceAtLeast(1L)) {
            val quote = BotSupplyPurchase.Quote(Item(id, purchase.amount), purchase.unitPrice, purchase.coins,
                direct = !purchase.shop)
            BotSupplyPurchase(bot, handler).buy(quote, ::live)
        }
        return true
    }

    private suspend fun openOne(): Boolean {
        if (!bot.inventory.contains(KEY) || !hasRewardSpace() ||
            bot.inventory.computeAmountForId(KEY) > remaining) {
            val amount = minOf(MAX_TRIP.toLong(), remaining.toLong(), owned(KEY)).toInt()
            if (!BankFetch.fetch(bot, BankFetch.Route.OrHome, restoreNoteMode = true, allowed = ::live) {
                    exactly(KEY, amount)
                    bankRest()
                }.fetched || !live()) return false
        }
        if (!bot.inventory.contains(KEY) || !hasRewardSpace()) return false
        if ((bot.position.z != chestPosition.z || bot.position.computeLongestDistance(chestPosition) > 2) &&
            !handler.webWalkTo(chestPosition.translate(0, -1), bank = BankAccess.NONE)) return false
        if (!live() || !bot.inventory.contains(KEY) || !hasRewardSpace()) return false
        val chest = world.locator.findObjectsOnTile(chestPosition) { it.id == CHEST }.firstOrNull() ?: return false
        keyBefore = bot.inventory.computeAmountForId(KEY)
        if (!handler.inventory.useItem(KEY).onObject(chest, ::live)) {
            settleOpening()
            return false
        }
        val finished = waitFor(15.seconds) {
            bot.inventory.computeAmountForId(KEY) < keyBefore && !bot.isLocked &&
                bot.actions.first(OpenCrystalChestAction::class.java) == null
        }
        if (!finished) {
            finishOpening()
            return false
        }
        return settleOpening()
    }

    /** Counts consumption once, including a native opening that finishes just before cancellation or logout. */
    private fun settleOpening(): Boolean {
        if (keyBefore < 0) return false
        val consumed = bot.inventory.computeAmountForId(KEY) < keyBefore
        keyBefore = -1
        if (consumed) {
            remaining--
            opened++
        }
        return consumed
    }

    private suspend fun bankRewards() {
        if (opened > 0 && isActionSafe() && !bot.inWilderness()) {
            withTimeoutOrNull(60_000L) { BankFetch.depositAll(bot, allowed = { isActionSafe() }).fetched }
        }
    }

    private fun finishOpening() {
        bot.actions.first(OpenCrystalChestAction::class.java)?.takeIf {
            it.gameObject.position == chestPosition
        }?.interrupt()
        settleOpening()
    }

    override suspend fun finish() = finishOpening()

    override suspend fun completed() {
        if (forProfit && opened > 0 && isActionSafe() && !bot.inWilderness()) {
            val rewards = openingStock.mapNotNull { (id, before) ->
                if (id == 995 || id == TOOTH_HALF || id == LOOP_HALF) return@mapNotNull null
                val gained = (owned(id) - before).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                if (gained > 0) id to gained else null
            }.sortedByDescending { (id, amount) -> bot.world.economy.getPrice(id) * amount }.toMap()
            bot.scriptStack.softPushHead(GoldAcquisitionCoordinator.liquidation(bot, 15.minutes))
        }
    }

    override fun snapshot(): ChestData {
        val pendingOpening = keyBefore >= 0 && bot.inventory.computeAmountForId(KEY) < keyBefore
        return ChestData().also {
            it.position = chestPosition
            it.duration = (deadline - System.currentTimeMillis()).coerceAtLeast(0L).milliseconds
            it.deadlineAt = deadline
            it.failures = failures
            it.forProfit = forProfit
            it.remaining = remaining - if (pendingOpening) 1 else 0
            it.coinsLeft = coinsLeft
            it.opened = opened + if (pendingOpening) 1 else 0
            it.assemblyBefore = assemblyBefore
            it.pendingId = pendingId
            it.pendingStock = pendingStock
            it.pendingPrice = pendingPrice
            it.failedPurchases = failedPurchases.toSet()
            it.paidPrices = paidPrices.toMap()
            it.openingStock = openingStock.toMap()
        }
    }
}
