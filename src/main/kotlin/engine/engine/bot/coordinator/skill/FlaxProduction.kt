package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import api.bot.action.trading.GatheringLiquidity
import api.bot.action.trading.NativeOutputDemand
import api.bot.action.trading.ProfitGatheringDemand
import api.bot.script.BotScript
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.ProductionSaleGuard
import api.bot.script.ProfitGatheringGoal
import api.bot.zone.ProductionZones
import api.predef.SKILL_CRAFTING
import api.predef.crafting
import api.predef.rand
import engine.bot.coordinator.belowStarterLevels
import game.bot.scripts.HarvestBotScript
import game.bot.scripts.HarvestBotScript.Companion.Harvestable
import game.bot.scripts.skills.SpinTextileBotScript.Companion.FLAX
import game.skill.crafting.textileCrafting.Textile
import game.skill.fletching.stringBow.Bow.Companion.BOW_STRING
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Dispatches raw sales and native wheel work against independent flax and bow string shortages.
 *
 * @author lare96
 */
internal object FlaxProduction {
    private const val MIN_PICK = 150
    private const val MAX_PICK = GatheringLiquidity.FLAX_LOT

    internal fun tripSize(available: Int): Int =
        if (available < MIN_PICK) 0 else rand(MIN_PICK, minOf(MAX_PICK, available))

    private fun mayPick(bot: Bot): Boolean = bot.belowStarterLevels()

    private fun pick(bot: Bot, amount: Int, duration: Duration, plan: ProductionPlan? = null): HarvestBotScript {
        val owned = bot.inventory.computeAmountForId(FLAX).toLong() + bot.bank.computeAmountForId(FLAX)
        val target = (owned + amount).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return HarvestBotScript(bot, Harvestable.FLAX, duration, ProductionZones.FLAX.toMutableList(),
            targetAmount = target, supplyDeadline = plan?.deadline ?: 0L, rawProfit = plan == null,
            spinningPlan = plan)
    }

    fun pickForSale(bot: Bot, forProfit: Boolean): BotScript? {
        if (!mayPick(bot)) return null
        val duration = rand(40, 60).minutes
        val quote = if (forProfit) ProfitGatheringDemand.quote(bot, FLAX, ticks = 4.0)
            else GatheringLiquidity.ordinaryOrShortage(bot, FLAX, ticks = 4.0, personal = true)
        if (quote == null) return null
        if (quote.shortage == null) {
            val amount = tripSize(quote.quantity)
            if (amount == 0) return null
            return pick(bot, amount, duration).also {
                it.profitGathering = ProfitGatheringGoal.create(bot, quote.copy(quantity = amount), duration)
            }
        }
        val working = ProfitGatheringGoal.workingStock(bot, FLAX)
        val missing = ProfitGatheringGoal.restockAmount(ProfitGatheringGoal.physical(bot, FLAX), working, 0)
        val amount = tripSize((missing.toLong() + quote.quantity).coerceAtMost(MAX_PICK.toLong()).toInt())
        if (amount <= missing) return null
        return pick(bot, amount, duration).also {
            it.profitGathering = ProfitGatheringGoal.restock(bot, quote.copy(quantity = amount - missing),
                working, amount, duration)
        }
    }

    /**
     * Commits the string output before travelling. Only the missing raw inputs can start a picking trip.
     */
    fun spin(bot: Bot, duration: Duration, forProfit: Boolean, personal: Int = 0): BotScript? {
        val textile = Textile.BOWSTRING
        if (duration <= Duration.ZERO || bot.crafting.staticLevel < textile.level || bot.crafting.level < textile.level ||
            !BotCombatActionHandler.mayGainExperience(bot, SKILL_CRAFTING)) return null
        val owned = bot.inventory.computeAmountForId(FLAX).toLong() + bot.bank.computeAmountForId(FLAX)
        val harvest = mayPick(bot)
        if (owned == 0L && !harvest) return null
        val selling = forProfit || personal == 0
        if (selling && !GatheringLiquidity.available(bot)) return null
        val unitCost = bot.world.economy.getPrice(FLAX).toLong().coerceIn(1L, Int.MAX_VALUE.toLong())
        val minimum = ProductionSaleGuard.minimumGross(unitCost, 1L, taxed = false)
        val bid = if (selling)
            NativeOutputDemand.depth(bot, BOW_STRING).firstOrNull { it.unitPrice >= minimum } else null
        if (forProfit && bid == null) return null
        val demand = bid?.quantity ?: if (selling) GatheringLiquidity.availableRoom(bot, BOW_STRING) else personal
        val capacity = if (harvest) rand(MIN_PICK, MAX_PICK) else owned.coerceAtMost(MAX_PICK.toLong()).toInt()
        val operations = minOf(demand, capacity)
        if (operations < 1) return null
        val missing = (operations - owned).coerceAtLeast(0L).toInt()
        val picks = if (missing > 0) maxOf(MIN_PICK, missing) else 0
        val trip = if (picks == 0) Duration.ZERO else 45.minutes
        val recipe = ProductionCatalogue.byOutput[BOW_STRING]?.firstOrNull { FLAX in it.inputs }
            ?.describe?.invoke(bot) ?: return null
        val now = System.currentTimeMillis()
        val guard = if (selling) ProductionSaleGuard(BOW_STRING, minimum, unitCost * operations, now) else null
        val plan = ProductionPlan(recipe, training = false, operations, 0L, mapOf(FLAX to unitCost),
            now + (duration + trip).inWholeMilliseconds, saleGuard = guard,
            allowAcquisition = false, mode = ProductionMode.PRODUCTION)
        if (picks == 0) return startWheel(bot, plan)
        if (!claim(bot, plan)) return null
        return pick(bot, picks, trip, plan)
    }

    internal fun claim(bot: Bot, plan: ProductionPlan): Boolean {
        val output = mapOf(BOW_STRING to plan.operations.toLong())
        val guard = plan.saleGuard ?: return true
        if (NativeOutputDemand.reserve(bot, guard.identity, output, plan.deadline,
                mapOf(BOW_STRING to guard.minimumPrice))) return true
        if (GatheringLiquidity.availableRoom(bot, BOW_STRING, guard.identity) < plan.operations) return false
        return NativeOutputDemand.track(bot, guard.identity, output, plan.deadline)
    }

    internal fun startWheel(bot: Bot, plan: ProductionPlan): BotScript? {
        val owned = bot.inventory.computeAmountForId(FLAX).toLong() + bot.bank.computeAmountForId(FLAX)
        val remaining = plan.deadline - System.currentTimeMillis()
        val script = if (remaining > 0L && owned >= plan.operations && claim(bot, plan))
            BotProductionPlanner.continuePlan(bot, plan, remaining.milliseconds) else null
        if (script == null) plan.saleGuard?.let { NativeOutputDemand.release(it.identity) }
        return script
    }
}
