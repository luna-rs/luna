package engine.bot.coordinator

import api.bot.action.trading.BotTradeManager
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
import game.bot.scripts.trading.SellToStoreBotScript
import game.skill.runecrafting.craftRune.CraftableRune
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivityWeights
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Chooses one bounded earning job for an account under its working cash target.
 *
 * @author lare96
 */
internal object GoldAcquisitionCoordinator {

    /**
     * Liquidates owned surplus before the account starts another gathering or production job.
     * Each visit uses native trade, alchemy or shop protections and rechecks the cash target on selection.
     */
    fun liquidationJobs(bot: Bot): List<() -> BotScript?> = listOf(
        { if (BotActivityWeights.needsStarterCoins(bot)) sellSurplus(bot) else null },
        { if (BotActivityWeights.needsStarterCoins(bot)) MagicScriptFactory.cashRecoveryAlchemy(bot, 20.minutes) else null },
        { if (BotActivityWeights.needsStarterCoins(bot))
            SellToStoreBotScript(bot, cashRecovery = true).takeIf { it.saleCandidates().isNotEmpty() } else null }
    )

    fun jobs(bot: Bot, allowRunecrafting: Boolean): List<() -> BotScript?> {
        val duration = 48.minutes
        fun job(select: () -> BotScript?): () -> BotScript? = {
            if (BotActivityWeights.needsStarterCoins(bot)) select() else null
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

    private fun sellSurplus(bot: Bot): BotScript? {
        val candidates = NativeOutputDemand.candidateIds(bot.world)
            .map { it to minOf(100, BotTradeManager.saleableAmount(bot, it)) }
            .filter { (id, quantity) -> BotTradeManager.hasNativeSaleStock(bot, id, quantity) }
            .sortedByDescending { (id, quantity) -> NativeOutputDemand.peakPrice(bot.world, id) * quantity }
        for ((id, available) in candidates) {
            val bid = NativeOutputDemand.depth(bot, id).firstOrNull() ?: continue
            val amount = minOf(available, bid.quantity)
            if (!BotTradeManager.hasNativeSaleStock(bot, id, amount) ||
                bid.unitPrice * amount < BotTradeManager.MINIMUM_OFFER_VALUE) continue
            NativeProductionSaleScript.createForOutput(bot, UUID.randomUUID().toString(), id, amount, bid.unitPrice,
                System.currentTimeMillis() + 20.minutes.inWholeMilliseconds)?.let { return it }
        }
        return null
    }

    private fun craftForBuyer(bot: Bot, duration: Duration): BotScript? =
        BotProductionPlanner.fundedRune(bot, bot.runecrafting.staticLevel, duration, CraftableRune.FIRE)
            ?: RunecraftingScriptFactory.highRuneProfitScript(bot, duration)
}
