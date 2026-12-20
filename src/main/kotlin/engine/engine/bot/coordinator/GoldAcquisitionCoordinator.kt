package engine.bot.coordinator

import api.bot.action.trading.BotGearDemand
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotStoreSales
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.BotScript
import api.predef.SKILL_THIEVING
import api.predef.magic
import api.predef.runecrafting
import api.predef.rand
import engine.bot.coordinator.skill.BotProductionPlanner
import engine.bot.coordinator.skill.MagicScriptFactory
import engine.bot.coordinator.skill.RunecraftingScriptFactory
import engine.bot.coordinator.skill.ThievingScriptFactory
import game.bot.scripts.trading.NativeProductionSaleScript
import game.skill.runecrafting.craftRune.CraftableRune
import io.luna.game.model.mob.bot.Bot
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Prioritizes surplus liquidation and concrete funding needs during ordinary profit visits.
 *
 * @author lare96
 */
internal object GoldAcquisitionCoordinator {

    fun needsCoins(bot: Bot): Boolean =
        BotGearDemand.needsFunding(bot) || RangedTrainingPlan.needsFunding(bot) ||
            BotStoreSales.isDesperate(bot)

    /**
     * Liquidates profitable surplus throughout the ordinary profit outing, independently of the coin balance.
     */
    fun liquidation(bot: Bot, duration: Duration): BotScript =
        SurplusLiquidationScript(bot, duration) { failed, deadline -> sellSurplus(bot, failed, deadline) }

    fun jobs(bot: Bot, allowRunecrafting: Boolean): List<() -> BotScript?> {
        val duration = 48.minutes
        fun job(select: () -> BotScript?): () -> BotScript? = {
            if (needsCoins(bot)) select() else null
        }
        val pickpocket = job { ThievingScriptFactory.goldScript(bot, duration) }
        val favorPickpocket = bot.skill(SKILL_THIEVING).staticLevel >= 55 && rand(0.7)
        return listOf(job { RuneRunningCoordinator.profitScript(bot, prioritize = true, runnerDuration = rand(60, 180).minutes) }) +
            listOfNotNull(
                pickpocket.takeIf { favorPickpocket },
                job { MagicScriptFactory.getAlchemyScript(bot, bot.magic.staticLevel, profit = true, duration = 144.minutes) },
                job { if (allowRunecrafting) craftForBuyer(bot, duration) else null },
                pickpocket.takeUnless { favorPickpocket }
            )
    }

    private fun sellSurplus(bot: Bot, failed: Set<Int>, deadline: Long): Pair<Int, BotScript>? {
        val candidates = NativeOutputDemand.candidateIds(bot.world)
            .filterNot { it in failed }
            .map { it to BotTradeManager.saleableAmount(bot, it) }
            .filter { (id, quantity) -> BotTradeManager.hasNativeSaleStock(bot, id, quantity) }
            .sortedByDescending { (id, quantity) -> NativeOutputDemand.peakPrice(bot.world, id) * quantity }
        for ((id, available) in candidates) {
            val guide = bot.world.economy.getPrice(id)
            val bid = NativeOutputDemand.depth(bot, id).firstOrNull {
                it.unitPrice in 1L..Int.MAX_VALUE.toLong() && BotStoreSales.meetsGuideFloor(
                    it.unitPrice.toInt(), guide, 1, BotStoreSales.MINIMUM_GUIDE_PERCENT)
            } ?: continue
            val maximum = (Int.MAX_VALUE / bid.unitPrice).toInt()
            val amount = minOf(available, bid.quantity, maximum)
            if (amount < 1 || !BotTradeManager.hasNativeSaleStock(bot, id, amount) ||
                bid.unitPrice * amount < BotTradeManager.MINIMUM_OFFER_VALUE) continue
            NativeProductionSaleScript.createForOutput(bot, UUID.randomUUID().toString(), id, amount,
                bid.unitPrice, deadline)?.let { return id to it }
        }
        return null
    }

    private fun craftForBuyer(bot: Bot, duration: Duration): BotScript? =
        BotProductionPlanner.fundedRune(bot, bot.runecrafting.staticLevel, duration, CraftableRune.FIRE)
            ?: RunecraftingScriptFactory.highRuneProfitScript(bot, duration)
}
