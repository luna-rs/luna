package api.bot.boss

import api.bot.action.BotLightSources
import api.predef.hitpoints
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot

/**
 * Owned supplies for a Giant Mole outing. Sealed lit lights survive the mole's mud; the native light-source table
 * supplies their brightness and item IDs. Owned unlit sources are lit with an owned tinderbox through native item use.
 * A worn mining helmet counts without being removed, and bank visits restore carried supplies before travel.
 *
 * @author lare96
 */
internal object GiantMoleTrip {

    /**
     * Native digging tool carried alongside the shared trip's healing provisions.
     */
    const val SPADE = 952

    /**
     * Tools and a real lit source are required independently of food remaining after an interrupted fight.
     */
    fun suppliesOwned(bot: Bot): Boolean = bot.itemTracker.contains(SPADE) && lightOwned(bot)

    /**
     * Whether the bot owns a sealed light, which the mole's mud can't put out.
     */
    fun lightOwned(bot: Bot): Boolean = BotLightSources.owned(bot, sealed = true) != null

    /**
     * Admission requires enough real remaining healing for this solo or grouped outing.
     */
    fun ready(bot: Bot, group: Boolean = false): Boolean = bot.hitpoints.staticLevel >= (if (group) 45 else 60) &&
        suppliesOwned(bot) && BossFood.ownedReady(bot, BossTarget.MOLE, group)

    /**
     * Rechecks physical supplies before attacks and after saved-session restoration or item loss.
     */
    fun carried(bot: Bot): Boolean = bot.inventory.contains(SPADE) &&
        BotLightSources.carried(bot, sealed = true)

    /**
     * Collects existing tools through native banking and verifies delivery, retaining an already worn lit helmet.
     */
    suspend fun collect(bot: Bot): Boolean {
        if (!bot.inventory.contains(SPADE) && (!bot.actionHandler.banking.withdraw(Item(SPADE)) ||
                    !bot.inventory.contains(SPADE))) return false
        return BotLightSources.collect(bot, sealed = true)
    }

    /**
     * Lights a collected source after the bank is closed, verifying the actual item transformation before travel.
     * Failed native clicks or interrupted lighting cannot authorize a dark-cave attack.
     */
    suspend fun ensureLit(bot: Bot): Boolean {
        return bot.inventory.contains(SPADE) && BotLightSources.ensureLit(bot, sealed = true)
    }
}
