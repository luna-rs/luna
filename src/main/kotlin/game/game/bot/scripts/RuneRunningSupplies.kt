package game.bot.scripts

import api.bot.Suspendable.delay
import api.bot.action.BotActionHandler.Companion.WEB_WALK_ATTEMPTS
import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.plan.BankAccess
import api.predef.itemDef
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.EntityState
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.varp.PersistentVarp
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Prepares and replenishes a 25-essence running load using native banks and shops.
 *
 * @author lare96
 */
internal class RuneRunningSupplies(private val bot: Bot, private val altar: Altar, val essenceId: Int,
                                   private val tripTimeout: Duration = RuneRunningCoordinator.tripTimeout(altar),
                                   private val walkAttempts: Int = WEB_WALK_ATTEMPTS,
                                   private val onRouteRetry: (() -> Unit)? = null) {
    private val handler = bot.actionHandler
    private val notedId get() = itemDef(essenceId).notedId.orElse(-1)

    fun ownedAccessItem(): Int? =
        listOf(altar.tiara, altar.talisman).firstOrNull { id ->
            RuneRunningCoordinator.owned(bot, id) > 0 || bot.equipment[Equipment.HEAD]?.id == id
        }

    suspend fun prepare(accessItem: Int?, loadEssence: Boolean = true, canContinue: () -> Boolean): Boolean =
        withTimeoutOrNull(tripTimeout) {
            retryAfterCombat(canContinue) { prepareAtBank(accessItem, loadEssence, canContinue) }
        } == true

    private suspend fun prepareAtBank(accessItem: Int?, loadEssence: Boolean, canContinue: () -> Boolean): Boolean {
        if (notedId < 0 || !canContinue() || !openBank()) return false

        val previousMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
        try {
            if (!handler.banking.depositInventory() || !handler.equipment.unequipAll() ||
                !handler.banking.depositInventory() || !canContinue()) return false
            handler.banking.clickBankingMode(false)
            if (accessItem != null && !handler.banking.withdraw(Item(accessItem), canContinue))
                return false
            if (altar == Altar.NATURE || altar == Altar.LAW) {
                val coins = bot.bank.computeAmountForId(COINS).coerceAtMost(1_000)
                if (coins < RuneRunningCoordinator.fare(altar) ||
                    (coins > 0 && !handler.banking.withdraw(Item(COINS, coins), canContinue)))
                    return false
            }
            if (loadEssence) {
                if (!handler.banking.withdraw(Item(essenceId, BATCH), canContinue) ||
                    bot.inventory.computeAmountForId(essenceId) != BATCH) return false
                val notes = bot.bank.computeAmountForId(essenceId) / BATCH * BATCH
                if (notes > 0) {
                    handler.banking.clickBankingMode(true)
                    if (!handler.banking.withdraw(Item(essenceId, notes), canContinue) ||
                        bot.inventory.computeAmountForId(notedId) != notes) return false
                }
            }
        } finally {
            if (bot.bank.isOpen) handler.banking.clickBankingMode(previousMode != 0)
            bot.overlays.closeWindows()
        }
        return canContinue() && (accessItem != altar.tiara || handler.equipment.equip(altar.tiara))
    }

    fun hasNotesForLoad(): Boolean = bot.inventory.computeAmountForId(notedId) >= BATCH

    suspend fun nextLoad(): Boolean = withTimeoutOrNull(tripTimeout) {
        if (!hasNotesForLoad() ||
            bot.inventory.computeAmountForId(essenceId) != 0) return@withTimeoutOrNull false
        val remainingNotes = bot.inventory.computeAmountForId(notedId) - BATCH
        retryAfterCombat {
            if (bot.inventory.computeAmountForId(essenceId) == BATCH) true
            else if (altar == Altar.NATURE) unnoteAtStore()
            else unnoteAtBank(remainingNotes)
        }
    } == true && bot.inventory.computeAmountForId(essenceId) == BATCH

    private suspend fun unnoteAtStore(): Boolean {
        val shop = bot.world.shops.lookup("Karamja General Store").orElse(null) ?: return false
        if (handler.shop.travelToShopDuringCombat(shop) == null) return false
        try {
            return shop.unnote(bot, notedId, BATCH)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun unnoteAtBank(remainingNotes: Int): Boolean {
        if (!openBank()) return false
        val previousMode = bot.varpManager.getValue(PersistentVarp.WITHDRAW_AS_NOTE)
        try {
            val toDeposit = bot.inventory.computeAmountForId(notedId) - remainingNotes
            if (toDeposit > 0 && !handler.banking.deposit(Item(notedId, toDeposit))) return false
            if (bot.inventory.computeAmountForId(notedId) != remainingNotes) return false
            val toWithdraw = BATCH - bot.inventory.computeAmountForId(essenceId)
            if (toWithdraw > 0) handler.banking.withdrawUnnoted(Item(essenceId, toWithdraw))
            return bot.inventory.computeAmountForId(essenceId) == BATCH
        } finally {
            if (bot.bank.isOpen) handler.banking.clickBankingMode(previousMode != 0)
            bot.overlays.closeWindows()
        }
    }

    private suspend fun retryAfterCombat(canContinue: () -> Boolean = { true }, action: suspend () -> Boolean): Boolean {
        while (bot.state == EntityState.ACTIVE && bot.isAlive && canContinue()) {
            if (!ActionSafety.COMBAT.await(bot) || !canContinue()) return false
            val inCombat = bot.combat.inCombat()
            val lastHit = bot.combat.lastAttackReceived
            if (action()) return true
            if (!inCombat && !bot.combat.inCombat() && bot.combat.lastAttackReceived == lastHit) return false
            delay(1.seconds)
        }
        return false
    }

    suspend fun walkToAltar(inside: Boolean): Boolean =
        withTimeoutOrNull(tripTimeout) {
            retryAfterCombat {
                val target = if (inside) altar.zone.inside else altar.exit
                val radius = if (inside) 3 else 2
                val reached = handler.webWalk(target, radius, attempts = walkAttempts,
                    bank = BankAccess.NONE, fallback = false, onRetry = onRouteRetry).success
                reached && if (inside) PlayerRuneRunningTerms.inside(altar, bot.position)
                else PlayerRuneRunningTerms.outside(altar, bot.position)
            }
        } == true

    suspend fun openBank(): Boolean {
        if (bot.bank.isOpen) return true
        val bank = handler.webWalkToNearestBank(attempts = walkAttempts, fallback = false,
            onRetry = onRouteRetry) ?: return false
        return handler.banking.open(bank)
    }
}
