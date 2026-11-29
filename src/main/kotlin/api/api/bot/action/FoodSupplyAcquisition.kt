package api.bot.action

import api.bot.action.trading.BotTradeIntentions
import api.bot.zone.ProductionZones
import api.bot.zone.SubZone
import api.predef.ext.totalItemAmount
import game.bot.scripts.skills.CookFoodBotScript
import game.player.item.consume.food.Food
import game.skill.cooking.cookFood.CookSource
import game.skill.cooking.cookFood.Food as RawFood
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration.Companion.minutes

/**
 * Cooks raw food a bot already owns into meals.
 *
 * @author lare96
 */
internal class FoodSupplyAcquisition(private val bot: Bot, private val handler: BotActionHandler) {
    private val purchase = BotSupplyPurchase(bot, handler)

    companion object {
        /**
         * The raw foods the bot can cook into healing meals now, on a range, without a production order holding them.
         */
        internal fun recipes(bot: Bot): List<RawFood> {
            val skill = bot.skill(Skill.COOKING)
            return RawFood.entries.filter { it.lvl <= minOf(skill.staticLevel, skill.level) &&
                it.source != CookSource.FIRE_ONLY && (Food.ID_TO_FOOD[it.cooked]?.heal ?: 0) > 0 &&
                BotTradeIntentions.productionLimit(bot, it.raw) == null }
        }
    }

    /**
     * Cooks up to [limit] of the best owned raw food that [worth] accepts.
     */
    suspend fun cookOwned(limit: Int, allowed: () -> Boolean, worth: (RawFood) -> Boolean = { true }): CookFoodBotScript? {
        val recipe = recipes(bot).filter { worth(it) && bot.totalItemAmount(it.raw) > 0 }
            .maxByOrNull { Food.ID_TO_FOOD.getValue(it.cooked).heal } ?: return null
        return cookIngredients(recipe, limit, allowed)
    }

    private suspend fun cookIngredients(recipe: RawFood, limit: Int, allowed: () -> Boolean): CookFoodBotScript? {
        if (limit <= 0) return null
        if (!allowed() || !purchase.safe() || !handler.banking.travelToBankDepositAll() ||
            !allowed() || !purchase.safe() || recipe !in recipes(bot)) return null
        val amount = minOf(limit, bot.bank.computeAmountForId(recipe.raw))
        if (amount <= 0) return null
        val zones = (ProductionZones.RANGES + SubZone.VARROCK_EAST_BANK + SubZone.AL_KHARID_BANK).toMutableList()
        return CookFoodBotScript(bot, recipe, 20.minutes, zones, amount)
    }
}
