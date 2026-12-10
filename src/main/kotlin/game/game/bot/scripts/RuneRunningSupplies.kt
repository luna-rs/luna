package game.bot.scripts

import api.bot.action.BotActionHandler.Companion.WEB_WALK_ATTEMPTS
import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.plan.BankAccess
import api.predef.itemDef
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.varp.PersistentVarp
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Prepares and replenishes a 25-essence running load using native banks and shops.
 *
 * @author lare96
 */
internal class RuneRunningSupplies(private val bot: Bot, private val altar: Altar, val essenceId: Int) {
    private val handler = bot.actionHandler
    private val notedId get() = itemDef(essenceId).notedId.orElse(-1)

    fun ownedAccessItem(): Int? =
        listOf(altar.tiara, altar.talisman).firstOrNull { id ->
            RuneRunningCoordinator.owned(bot, id) > 0 || bot.equipment[Equipment.HEAD]?.id == id
        }

    suspend fun prepare(accessItem: Int?, acquire: Boolean, canContinue: () -> Boolean): Boolean =
        withTimeoutOrNull(RuneRunningCoordinator.tripTimeout(altar)) {
            if (notedId < 0 || !canContinue()) return@withTimeoutOrNull false
            val stock = RuneRunningCoordinator.owned(bot, essenceId) + bot.inventory.computeAmountForId(notedId)
            if (acquire && stock < 2 * BATCH) handler.shop.obtainWantedItem(essenceId, 2 * BATCH)
            if (!canContinue() || !openBank()) return@withTimeoutOrNull false

            val previousMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
            try {
                if (!handler.banking.depositInventory() || !handler.equipment.unequipAll() ||
                    !handler.banking.depositInventory() || !canContinue()) return@withTimeoutOrNull false
                handler.banking.clickBankingMode(false)
                if (accessItem != null && !handler.banking.withdraw(Item(accessItem), canContinue))
                    return@withTimeoutOrNull false
                if (altar == Altar.NATURE || altar == Altar.LAW) {
                    val coins = bot.bank.computeAmountForId(COINS).coerceAtMost(1_000)
                    if (coins < RuneRunningCoordinator.fare(altar) ||
                        (coins > 0 && !handler.banking.withdraw(Item(COINS, coins), canContinue)))
                        return@withTimeoutOrNull false
                }
                if (!handler.banking.withdraw(Item(essenceId, BATCH), canContinue) ||
                    bot.inventory.computeAmountForId(essenceId) != BATCH) return@withTimeoutOrNull false

                val notes = bot.bank.computeAmountForId(essenceId) / BATCH * BATCH
                if (acquire && notes < BATCH) return@withTimeoutOrNull false
                if (notes > 0) {
                    handler.banking.clickBankingMode(true)
                    if (!handler.banking.withdraw(Item(essenceId, notes), canContinue) ||
                        bot.inventory.computeAmountForId(notedId) != notes) return@withTimeoutOrNull false
                }
            } finally {
                if (bot.bank.isOpen) handler.banking.clickBankingMode(previousMode != 0)
                bot.overlays.closeWindows()
            }
            canContinue() && (accessItem != altar.tiara || handler.equipment.equip(altar.tiara))
        } == true

    suspend fun nextLoad(): Boolean = withTimeoutOrNull(RuneRunningCoordinator.tripTimeout(altar)) {
        if (!ActionSafety.NON_COMBAT.allows(bot) || bot.inventory.computeAmountForId(notedId) < BATCH ||
            bot.inventory.computeAmountForId(essenceId) != 0) return@withTimeoutOrNull false
        if (altar == Altar.NATURE) {
            val shop = bot.world.shops.lookup("Karamja General Store").orElse(null) ?: return@withTimeoutOrNull false
            if (handler.shop.travelToShop(shop) == null) return@withTimeoutOrNull false
            try {
                shop.unnote(bot, notedId, BATCH)
            } finally {
                bot.overlays.closeWindows()
            }
        } else {
            if (!openBank()) return@withTimeoutOrNull false
            val previousMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
            try {
                handler.banking.deposit(Item(notedId, BATCH)) &&
                        handler.banking.withdrawUnnoted(Item(essenceId, BATCH))
            } finally {
                if (bot.bank.isOpen) handler.banking.clickBankingMode(previousMode != 0)
                bot.overlays.closeWindows()
            }
        }
    } == true && bot.inventory.computeAmountForId(essenceId) == BATCH

    suspend fun walkToAltar(inside: Boolean): Boolean =
        withTimeoutOrNull(RuneRunningCoordinator.tripTimeout(altar)) {
            val reached = if (inside) {
                handler.webWalkTo(altar.zone, radius = 3, attempts = WEB_WALK_ATTEMPTS,
                    bank = BankAccess.NONE, fallback = false)
            } else {
                handler.webWalkTo(altar.exit, radius = 2, attempts = WEB_WALK_ATTEMPTS,
                    bank = BankAccess.NONE, fallback = false)
            }
            reached && if (inside) PlayerRuneRunningTerms.inside(altar, bot.position)
            else PlayerRuneRunningTerms.outside(altar, bot.position)
        } == true

    suspend fun openBank(): Boolean {
        if (bot.bank.isOpen) return true
        val bank = handler.webWalkToNearestBank(attempts = WEB_WALK_ATTEMPTS, fallback = false) ?: return false
        return handler.banking.open(bank)
    }
}
