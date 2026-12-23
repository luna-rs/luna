package game.bot.scripts

import api.bot.bank.BankFetch
import api.bot.script.BotScript.ActionSafety
import api.predef.ext.totalItemAmount
import api.predef.world
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.content.dwarfMulticannon.CannonStage
import game.content.dwarfMulticannon.DwarfMulticannon
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity

/**
 * What a bot takes from the bank for its cannon: the four parts, and the cannonballs of one outing.
 *
 * This isn't on the combat kit ([BotCombatKit]), which tops up each of its supplies on its own and before the food. A
 * cannon is only worth taking whole, in the space the food leaves, and the trip goes on without it. So it is one order
 * ([BankFetch.atOpenBank]), which takes nothing unless all of it fits.
 *
 * Where a bot may use its cannon, and setting it up, loading it and picking it up again, are [CannonBotSupport]'s.
 *
 * @author lare96
 */
internal object CannonPacking {

    /**
     * Packs an owned cannon at an already-open bank, which stays open. Failure leaves ordinary combat available.
     * The outing carries no more balls than its budget, since the native loading menu fills the magazine at once.
     *
     * @param rangedTraining Whether the cannon trains Ranged, which takes at least one full load if the bot owns it.
     * @return How many cannonballs the bot packed with the cannon, or `0` if it goes without one.
     */
    suspend fun pack(bot: Bot, rangedTraining: Boolean): Int {
        val owned = bot.totalItemAmount(DwarfMulticannon.CANNONBALL)
        val allowance = allowance(wealth(bot), world.economy.getRealPrice(DwarfMulticannon.CANNONBALL), owned,
            bot.personality.confidence, bot.personality.intelligence,
            bot.preferences.likesActivity(BotActivity.TRAINING_COMBAT) ||
                bot.preferences.likesActivity(BotActivity.PROFIT_COMBAT))
        val count = if (rangedTraining) maxOf(allowance, minOf(owned, DwarfMulticannon.MAX_AMMO)) else allowance
        if (count < DwarfMulticannon.MAX_AMMO) return 0
        val packed = BankFetch.atOpenBank(bot, allowed = { ActionSafety.NON_COMBAT.allows(bot) }) {
            CannonStage.PARTS.forEach { take(it) }
            exactly(DwarfMulticannon.CANNONBALL, count)
        }
        return if (packed.fetched && bot.inventory.computeAmountForId(DwarfMulticannon.CANNONBALL) == count)
            count else 0
    }

    /**
     * Uses 0.5–2% of locally owned economy value per outing, capped at 1,000 owned balls.
     * Confidence, intelligence and combat affinity increase spending within this outing limit.
     * Invalid prices disable optional cannon use rather than inventing an ammunition price.
     */
    internal fun allowance(wealth: Double, price: Double, owned: Int, confidence: Double,
                           intelligence: Double, likesCombat: Boolean): Int {
        if (!wealth.isFinite() || wealth <= 0 || !price.isFinite() || price <= 0 || owned <= 0) return 0
        val fraction = 0.005 + 0.0075 * confidence.coerceIn(0.0, 1.0) +
            0.005 * intelligence.coerceIn(0.0, 1.0) + if (likesCombat) 0.0025 else 0.0
        return minOf(owned, 1000, (wealth * fraction / price).toInt().coerceAtLeast(0))
    }

    private fun wealth(bot: Bot): Double = bot.itemTracker.entrySet().sumOf {
        val value = if (it.element == 995) 1.0 else world.economy.getRealPrice(it.element)
        if (value.isFinite() && value > 0) value * it.count else 0.0
    }
}
