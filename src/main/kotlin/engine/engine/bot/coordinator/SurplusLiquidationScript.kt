package engine.bot.coordinator

import api.bot.action.trading.BotTradeManager
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import engine.bot.coordinator.skill.MagicScriptFactory
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.skills.AlchemyBotScript
import game.bot.scripts.trading.SellToStoreBotScript
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Continues liquidating actual surplus across funded sales, owned-supply alchemy and fair shop sales.
 * Failed opportunities are skipped until a successful sale changes the account; all children share its deadline.
 *
 * @author lare96
 */
internal class SurplusLiquidationScript(bot: Bot, duration: Duration,
                                       private val marketSale: (Set<Int>, Long) -> Pair<Int, BotScript>?) :
    DynamicBotScript(bot) {

    override val actionSafety = ActionSafety.NON_COMBAT
    private val deadline = System.currentTimeMillis() + duration.inWholeMilliseconds
    private val failedMarketItems = HashSet<Int>()
    private var alchemyFailed = false
    private var shopFailed = false
    private var child: BotScript? = null
    private var marketItem: Int? = null
    private var marketStock = 0
    var madeProgress = false
        private set

    override suspend fun run(): Boolean {
        child?.let { previous ->
            val id = marketItem
            val progressed = when (previous) {
                is AlchemyBotScript -> previous.successfulCasts > 0
                is SellToStoreBotScript -> previous.soldUnits > 0L
                else -> id != null && BotTradeManager.transferableAmount(bot, id) < marketStock
            }
            if (progressed) {
                madeProgress = true
                failedMarketItems.clear()
                alchemyFailed = false
                shopFailed = false
            } else when {
                id != null -> failedMarketItems += id
                previous is AlchemyBotScript -> alchemyFailed = true
                previous is SellToStoreBotScript -> shopFailed = true
                else -> Unit
            }
        }
        val remaining = (deadline - System.currentTimeMillis()).milliseconds
        if (remaining <= Duration.ZERO || !actionSafety.allows(bot) || bot.inWilderness()) return true

        val market = marketSale(failedMarketItems, minOf(deadline, System.currentTimeMillis() + 20.minutes.inWholeMilliseconds))
        marketItem = market?.first
        marketStock = marketItem?.let { BotTradeManager.transferableAmount(bot, it) } ?: 0
        val next = market?.second
            ?: (if (!alchemyFailed) MagicScriptFactory.cashRecoveryAlchemy(bot, remaining) else null)
            ?: (if (!shopFailed) SellToStoreBotScript(bot, afterMarketAttempt = true, duration = remaining)
                .takeIf { it.saleCandidates().isNotEmpty() } else null)
            ?: return true
        child = next
        bot.scriptStack.pushHead(next)
        return false
    }
}
