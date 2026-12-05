package game.bot.scripts.tools

import api.bot.action.tools.BotTools
import api.bot.script.DynamicBotScript
import api.bot.script.ProductionPlan
import api.predef.ext.totalItemAmount
import engine.bot.coordinator.skill.ProductionCatalogue
import game.bot.scripts.skills.SmithBarBotScript
import game.bot.scripts.trading.TradeBotScript
import game.skill.smithing.smithBar.SmithingItem
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration.Companion.minutes

/**
 * The [BotTools.Way.TOOL_MAKE] session: smiths the axe [tool] from a bar.
 *
 * A bot that owns the bar goes straight to an anvil. One that has none buys a bar from players at a market first. Only
 * axes can be smithed in this version, and only at the smithing level the table sets.
 *
 * @author TheLining
 */
class MakeToolScript(bot: Bot, private val tool: Int, private val item: SmithingItem) : DynamicBotScript(bot) {

    private companion object {

        /**
         * How long the bot has to smith.
         */
        val SMITH = 6.minutes

        /**
         * How long the bot has to buy a bar.
         */
        const val BAR_MILLIS = 10 * 60_000L
    }

    private var boughtBar = false

    private var smithed = false

    override suspend fun run(): Boolean {
        val bar = item.barType.id
        if (bot.totalItemAmount(tool) > 0 || bot.scriptStack.current() !== this) return done()
        if (bot.totalItemAmount(bar) < 1) {
            if (boughtBar) return done()
            boughtBar = true
            val trade = TradeBotScript.buySpecific(bot, bar, 1, System.currentTimeMillis() + BAR_MILLIS) ?: return done()
            bot.log("Tools: buying a ${BotTools.name(bar)} to smith ${BotTools.name(tool)}.")
            bot.scriptStack.pushHead(trade)
            return false
        }
        if (smithed) return done()
        val recipe = ProductionCatalogue.entries.firstOrNull {
            it.skill == Skill.SMITHING && tool in it.outputs
        }?.describe?.invoke(bot) ?: return done()
        val plan = ProductionPlan(recipe, training = true, operations = 1, maximumCoins = 0L,
            maximumUnitPrices = (recipe.materials.keys + recipe.tools).associateWith { 1L },
            deadline = System.currentTimeMillis() + SMITH.inWholeMilliseconds,
            fixedTrainingBatch = true, allowAcquisition = false)
        smithed = true
        bot.log("Tools: smithing ${BotTools.name(tool)}.")
        bot.scriptStack.pushHead(SmithBarBotScript(bot, mutableListOf(item), SMITH).planProduction(plan))
        return false
    }

    private fun done(): Boolean {
        BotTools.concluded(bot)
        bot.log("Tools: ${if (bot.totalItemAmount(tool) > 0) "made" else "did not make"} ${BotTools.name(tool)}.")
        return true
    }
}
