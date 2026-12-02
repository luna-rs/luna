package api.bot.action.trading

import api.bot.webwalk.walk.BankWithdrawal
import engine.bank.Banking
import engine.bank.QuestBank
import io.luna.game.model.Entity
import io.luna.game.model.Position
import io.luna.game.model.mob.Player

/**
 * Local marketplaces and accessible banking facilities for player advertisements.
 *
 * @author lare96
 */
internal object PlayerTradeArea {
    fun contains(player: Player): Boolean =
        BotMarketplace.entries.any { it.contains(player.position) } ||
                banks(player, Position.VIEWING_DISTANCE).any()

    fun fetchBanks(player: Player): List<Entity> = banks(player, 32)
        .sortedBy { it.position.computeLongestDistance(player.position) }.toList()

    private fun banks(player: Player, radius: Int): Sequence<Entity> = sequence {
        val position = player.position
        val locator = player.world.locator
        yieldAll(locator.findObjects(position, radius) {
            it.id in Banking.bankingObjects && it.position.isWithinDistance(position, radius) &&
                    QuestBank.forObject(it.id)?.passes(player) != false
        })
        yieldAll(locator.findNpcs(position, radius) {
            it.position.isWithinDistance(position, radius) && BankWithdrawal.isBanker(it)
        })
    }
}
