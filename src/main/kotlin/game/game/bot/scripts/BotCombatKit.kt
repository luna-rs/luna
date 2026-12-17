package game.bot.scripts

import api.bot.bank.Supplies
import api.bot.bank.Supply
import api.bot.bank.Supply.WhenNone

/**
 * What a combat bot takes from the bank for its trip, whatever gear it fights in: the anti-dragon shield among dragons
 * and the tools that get it into its camp. The trip kit tops these up after [NpcCombatScript.beforeKitTopUp] and before
 * [NpcCombatScript.onBankOpen], which still takes the weapon, ammunition, runes and food.
 *
 * How bot banking fits together: see [api.bot.bank.BankTrip].
 *
 * @author TheLining
 */
internal object BotCombatKit {

    /**
     * The anti-dragon shield.
     */
    private const val ANTI_DRAGON_SHIELD = 1540

    /**
     * @param shield Whether the trip goes among dragons, where the bot wears an anti-dragon shield.
     * @param tools The tools for getting into its camps ([NpcCombatScript.travelTools]). They must be in the inventory:
     * the gear the bot fights in may take the place of one it wields.
     * @return The supplies, in the order the bank hook used to take them.
     */
    fun fixed(shield: Boolean, tools: List<Int>): List<Supply> = buildList {
        if (shield) add(Supplies.item(ANTI_DRAGON_SHIELD, whenNone = WhenNone.Want(3)))
        for (tool in tools) add(Supplies.item(tool, whenNone = WhenNone.Want(3), worn = false))
    }
}
