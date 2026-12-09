package game.bot.scripts.skills

import api.bot.action.BotPotionDecanting
import api.bot.action.BotSupplySources
import api.bot.isRealBot
import api.bot.action.trading.BotMerchantCapital
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.InventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.BotScript.ActionSafety
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.ProductionRecipe
import api.bot.script.ProductionStockGoal
import api.bot.script.StationaryInventoryBotScript
import api.bot.script.productionBatch
import api.bot.zone.SubZone
import api.predef.SKILL_HERBLORE
import api.predef.rand
import api.predef.itemDef
import com.google.gson.JsonObject
import engine.bot.coordinator.skill.BotProductionPlanner
import engine.bot.coordinator.skill.ProductionCoordinator
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.trading.NativeProductionSaleScript
import game.bot.scripts.trading.TradeBotScript
import game.player.item.consume.potion.PotionFamily
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Converts a finite, funded potion basket with ordinary manual combining, one complete four-bottle round at a time.
 * Interrupted rounds end their goal with every real remainder retained, rather than replenishing spent inputs.
 *
 * @author lare96
 */
class DecantPotionBotScript(
    bot: Bot,
    val family: PotionFamily,
    duration: Duration,
    zones: MutableList<SubZone> = StationaryInventoryBotScript.zonesForSkill(SKILL_HERBLORE)
) : InventoryBotScript(bot, duration, zones) {
    companion object {
        const val EMPTY_VIAL = 229
        private const val INPUT_BOTTLES = 4
        private const val OUTPUT_BOTTLES = 3
        private const val MIN_ROUNDS = 100 / INPUT_BOTTLES
        private const val MAX_ROUNDS = 500 / INPUT_BOTTLES

        /**
         * The economic round contains every bottle, including its explicitly zero-valued empty vial.
         */
        fun recipe(family: PotionFamily, marketSale: Boolean = true) = ProductionRecipe(
            if (marketSale) "decant:${family.fourDose}" else "decant:stock:${family.fourDose}", SKILL_HERBLORE, 1,
            mapOf(family.threeDose to INPUT_BOTTLES), emptySet(),
            mapOf(family.fourDose to OUTPUT_BOTTLES, EMPTY_VIAL to 1), 0.0,
            zeroValueByproducts = setOf(EMPTY_VIAL))

        /**
         * Targets 100 to 500 input bottles of one family within the account's budget and available supply.
         */
        internal fun select(bot: Bot, duration: Duration, forProfit: Boolean): InventoryBotScript? {
            if (duration <= Duration.ZERO || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.inWilderness() || !bot.isRealBot() || bot.isTemporary) return null
            val merchant = bot.preferences.isMerchant
            val comparesPrices = merchant || bot.personality.isIntelligent
            val capital = if (merchant) BotMerchantCapital.snapshot(bot) else null
            if (capital?.busy == true || capital?.cashRecovery == true) return null
            val purse = capital?.electiveCoins ?: BotTradeManager.transferableAmount(bot, 995).toLong()
            val time = minOf(duration, 45.minutes)
            val requestedRounds = rand(MIN_ROUNDS, MAX_ROUNDS)
            val listings by lazy {
                TradeBotScript.carriedSupply(bot, PotionFamily.ALL.flatMap { listOf(it.threeDose, it.fourDose) }.toSet())
                    .groupBy { it.id }
            }
            return PotionFamily.ALL.shuffled().firstNotNullOfOrNull { family ->
                val input = family.threeDose
                val output = family.fourDose
                if (!itemDef(input).isTradeable || !itemDef(output).isTradeable ||
                    BotTradeIntentions.explicitWantedTarget(bot, input) > 0) return@firstNotNullOfOrNull null
                val openingStock = if (forProfit) null else {
                    val target = bot.preferences.getWantedItem(output)?.target()?.takeIf { it > 0 }
                        ?: return@firstNotNullOfOrNull null
                    ProductionCoordinator.stockAmount(bot, output).takeIf { it < target }
                        ?: return@firstNotNullOfOrNull null
                }
                val bids = if (comparesPrices && forProfit) NativeOutputDemand.depth(bot, output) else emptyList()
                val roundsLimit = if (comparesPrices && forProfit)
                    minOf(requestedRounds, (bids.maxOfOrNull { it.quantity } ?: 0) / OUTPUT_BOTTLES)
                else requestedRounds
                if (roundsLimit < MIN_ROUNDS) return@firstNotNullOfOrNull null
                val owned = minOf(INPUT_BOTTLES * roundsLimit, BotTradeManager.transferableAmount(bot, input))
                val missing = INPUT_BOTTLES * roundsLimit - owned
                fun tiers(id: Int, maximum: Int): List<Pair<Int, Long>> =
                    listings[id].orEmpty().map { it.quantity to it.unitPrice } +
                        listOfNotNull(BotSupplySources.reachableQuote(bot, id, maximum)
                            ?.let { it.quantity to it.maximumUnitPrice })

                val lot = if (missing == 0) null else affordableLot(tiers(input, missing), missing, purse)
                val rounds = (owned + (lot?.first ?: 0)) / INPUT_BOTTLES
                if (rounds < MIN_ROUNDS) return@firstNotNullOfOrNull null
                val inputs = rounds * INPUT_BOTTLES
                val outputs = rounds * OUTPUT_BOTTLES
                val stockInputs = minOf(inputs, owned)
                val unitPrice = lot?.second ?: 1L
                val cost = unitPrice * (inputs - stockInputs)
                if (comparesPrices) {
                    val economy = bot.world.economy
                    val inputCost = cost + if (stockInputs == 0) 0L else stockInputs * economy.getPrice(input)
                    val worthIt = if (forProfit) {
                        val bid = bids.firstOrNull { it.quantity >= outputs } ?: return@firstNotNullOfOrNull null
                        outputs * bid.unitPrice > inputCost
                    } else {
                        val replacement = affordableLot(tiers(output, outputs), outputs, Long.MAX_VALUE)
                            ?.takeIf { it.first == outputs }?.second ?: economy.getPrice(output)
                        outputs * replacement >= inputCost
                    }
                    if (!worthIt) return@firstNotNullOfOrNull null
                }
                val stockGoal = openingStock?.let {
                    ProductionStockGoal(output, (it + outputs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }
                DecantPotionBotScript(bot, family, time).planProduction(ProductionPlan(
                    recipe(family, marketSale = false), training = false, operations = rounds,
                    maximumCoins = cost, maximumUnitPrices = mapOf(input to unitPrice),
                    deadline = System.currentTimeMillis() + time.inWholeMilliseconds,
                    mode = ProductionMode.PRODUCTION, stockGoal = stockGoal))
            }
        }

        private fun affordableLot(tiers: List<Pair<Int, Long>>, wanted: Int, coins: Long): Pair<Int, Long>? {
            var depth = 0L
            var best: Pair<Int, Long>? = null
            for ((quantity, price) in tiers.sortedBy { it.second }) {
                if (price <= 0L) continue
                depth += quantity
                val covered = minOf(wanted.toLong(), depth, coins / price).toInt()
                if (covered > (best?.first ?: 0)) best = covered to price
                if (covered == wanted) break
            }
            return best
        }

        /**
         * Persisted interruption guards prevent a partial round from buying its original inputs again after relog.
         *
         * @author lare96
         */
        class DecantPotionData : InventoryScriptData() {
            var familyId = -1
            var roundInProgress = false
            var interruptedRound = false
            var completedForSale = 0

            override fun load(data: JsonObject) {
                super.load(data)
                familyId = data.get("family_id").asInt
                roundInProgress = data.get("round_in_progress")?.asBoolean ?: false
                interruptedRound = data.get("interrupted_round")?.asBoolean ?: false
                completedForSale = data.get("completed_for_sale")?.asInt ?: 0
                require(completedForSale in 0..MAX_ROUNDS)
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("family_id", familyId)
                data.addProperty("round_in_progress", roundInProgress)
                data.addProperty("interrupted_round", interruptedRound)
                if (completedForSale > 0) data.addProperty("completed_for_sale", completedForSale)
            }
        }
    }

    override val verifiedProductionWithdrawals = true
    private val materials = listOf(Item(family.threeDose, INPUT_BOTTLES))
    private var roundInProgress = false
    private var interruptedRound = false
    private var completedForSale = 0

    constructor(bot: Bot, data: DecantPotionData) : this(bot,
        requireNotNull(PotionFamily.forId(data.familyId)).also { require(it.fourDose == data.familyId) },
        data.duration, data.zones) {
        restoreInventoryState(data)
        roundInProgress = data.roundInProgress
        interruptedRound = data.interruptedRound
        completedForSale = data.completedForSale
    }

    private fun validGoal(): Boolean = productionPlan?.let { plan ->
        !plan.training && if (plan.recipe == recipe(family, marketSale = false))
            plan.mode == ProductionMode.PRODUCTION && BotTradeIntentions.explicitWantedTarget(bot, family.threeDose) == 0
        else plan.recipe == recipe(family) && plan.personalUsePrices.isEmpty() &&
            !BotTradeIntentions.hasPersonalPotionReserve(bot, family)
    } == true

    override fun inventorySupplyInitAllowed(resumed: Boolean): Boolean =
        !roundInProgress && !interruptedRound && validGoal()

    override fun withdraw(): List<Item> {
        if (!validGoal() || interruptedRound || roundInProgress) {
            stop()
            return emptyList()
        }
        return materials
    }

    override fun bankWithdraw(): List<Item> {
        if (!validGoal() || interruptedRound || roundInProgress) {
            stop()
            return emptyList()
        }
        return bot.productionBatch(materials)
    }

    override suspend fun onInventoryBankRequested(): Boolean =
        requestProductionBank(bot.inventory.computeNonDynamicAmountForId(family.threeDose) >= INPUT_BOTTLES)

    private fun roundAllowed(): Boolean = !isPaused() && !isTerminated() && bot.state == EntityState.ACTIVE &&
        isActionSafe() && validGoal() && remainingDuration() > Duration.ZERO &&
        (productionPlan?.deadline ?: 0L) > System.currentTimeMillis()

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(bot.inventory.computeNonDynamicAmountForId(family.threeDose) >= INPUT_BOTTLES)) return true
        val plan = productionPlan
        if (plan == null || !roundAllowed() || !BotProductionPlanner.remainsUseful(bot, plan)) {
            stop()
            return false
        }
        val slots = bot.inventory.withIndex().filter { (_, item) ->
            item?.id == family.threeDose && item.amount == 1 && !item.isDynamic
        }.take(INPUT_BOTTLES).map { it.index }
        if (slots.size != INPUT_BOTTLES) { stop(); return false }
        val before = (family.ids + EMPTY_VIAL).associateWith { bot.inventory.computeAmountForId(it) }
        var complete = false
        roundInProgress = true
        try {
            if (!BotPotionDecanting.combine(bot, slots[0], slots[1], ::roundAllowed) ||
                !BotPotionDecanting.combine(bot, slots[2], slots[3], ::roundAllowed)) return false
            val partials = slots.filter { bot.inventory[it]?.id == family.twoDose }
            if (partials.size != 2 ||
                !BotPotionDecanting.combine(bot, partials[0], partials[1], ::roundAllowed)) return false
            complete = bot.inventory.computeAmountForId(family.threeDose) == before.getValue(family.threeDose) - INPUT_BOTTLES &&
                bot.inventory.computeAmountForId(family.fourDose) == before.getValue(family.fourDose) + OUTPUT_BOTTLES &&
                bot.inventory.computeAmountForId(family.twoDose) == before.getValue(family.twoDose) &&
                bot.inventory.computeAmountForId(family.oneDose) == before.getValue(family.oneDose) &&
                bot.inventory.computeAmountForId(EMPTY_VIAL) == before.getValue(EMPTY_VIAL) + 1
            if (complete && plan.recipe == recipe(family, marketSale = false) && plan.stockGoal == null)
                completedForSale++
            return complete
        } finally {
            if (complete) roundInProgress = false
            else {
                interruptedRound = true
                stop()
            }
        }
    }

    override suspend fun finish() {
        if (isPaused() || completedForSale == 0) return
        val id = family.fourDose
        val deadline = System.currentTimeMillis() + 5.minutes.inWholeMilliseconds
        val price = bot.world.economy.getPrice(id).coerceIn(1L, Int.MAX_VALUE.toLong())
        val sale = NativeProductionSaleScript.createForOutput(bot, UUID.randomUUID().toString(), id,
            completedForSale * OUTPUT_BOTTLES, price, deadline, advertiseStock = true)
        completedForSale = 0
        sale?.let(bot.scriptStack::softPushHead)
    }

    override fun onPaused() {
        if (roundInProgress) {
            interruptedRound = true
            stop()
        }
    }

    override fun snapshot(): DecantPotionData = DecantPotionData().also {
        it.familyId = family.fourDose
        it.roundInProgress = roundInProgress
        it.interruptedRound = interruptedRound
        it.completedForSale = completedForSale
        saveInventoryState(it)
    }
}
