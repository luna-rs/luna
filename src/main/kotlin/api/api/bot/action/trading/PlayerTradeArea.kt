package api.bot.action.trading

import api.bot.webwalk.walk.BankWithdrawal
import engine.bank.Banking
import engine.bank.QuestBank
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.`object`.GameObject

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

    /**
     * Finds a bank the player can use from the current tile.
     */
    fun reachableBank(player: Player): Entity? = banks(player, 2).firstOrNull { canReachBank(player, it) }

    /**
     * Checks that a selected bank is still available during a local withdrawal.
     */
    fun canReachBank(player: Player, bank: Entity): Boolean {
        if (bank.state != EntityState.ACTIVE || bank.position.z != player.position.z) return false
        val world = player.world
        val policy = when (bank) {
            is Npc -> Banking.BANKER_POLICY.takeIf {
                world.npcs[bank.index] === bank && BankWithdrawal.isBanker(bank)
            }
            is GameObject -> InteractionPolicy.STANDARD_SIZE.takeIf {
                bank.isVisibleTo(player) && world.objects.findAll(bank.position).anyMatch { it === bank } &&
                    QuestBank.forObject(bank.id)?.passes(player) != false
            }
            else -> null
        } ?: return false
        return world.collisionManager.reached(player, bank, policy)
    }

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
