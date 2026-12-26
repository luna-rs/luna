package game.bot.scripts

import api.bot.Suspendable.delay
import api.bot.action.BotActionHandler.Companion.WEB_WALK_ATTEMPTS
import api.bot.bank.BankFetch
import api.bot.script.BotScript.ActionSafety
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.plan.BankItems
import api.bot.webwalk.plan.Spend
import api.bot.webwalk.plan.Withdrawal
import api.bot.webwalk.walk.BankView
import api.bot.webwalk.walk.BankWithdrawal
import api.bot.webwalk.walk.WebWalker
import api.predef.itemDef
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.RuneRunningCoordinator.BATCH
import engine.bot.coordinator.RuneRunningCoordinator.COINS
import game.item.degradable.jewellery.TeleportJewellery
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.EntityState
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.future.await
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
    private val natureStore get() = bot.world.shops.lookup("Jiminua's Jungle Store.").orElse(null)
    private val notedId get() = itemDef(essenceId).notedId.orElse(-1)

    private enum class Phase { PREPARING, BANK, TO_STORE, AT_STORE, OUTBOUND, RETURNING, AT_ALTAR }

    private var inside = false
    private var phase = Phase.PREPARING
    private val altarName = altar.name.lowercase().replaceFirstChar { it.uppercaseChar() }

    fun statusMessage(): String = when (phase) {
        Phase.PREPARING -> "I'm getting my supplies ready."
        Phase.BANK -> if (bot.bank.isOpen) "I'm at the bank getting my supplies ready."
            else "I'm still on my way to the bank."
        Phase.TO_STORE -> "I'm on my way to the general store."
        Phase.AT_STORE -> "I'm getting the essence at the general store."
        Phase.OUTBOUND, Phase.RETURNING, Phase.AT_ALTAR -> when {
            PlayerRuneRunningTerms.inside(altar, bot.position) -> "I'm here inside the $altarName altar."
            PlayerRuneRunningTerms.outside(altar, bot.position) -> "I'm here outside the $altarName altar."
            phase == Phase.OUTBOUND -> "I'm heading to the $altarName altar."
            else -> "I'm heading back to you now."
        }
    }

    fun ownedAccessItem(): Int? =
        listOf(altar.tiara, altar.talisman).firstOrNull { id ->
            RuneRunningCoordinator.owned(bot, id) > 0 || bot.equipment[Equipment.HEAD]?.id == id
        }

    suspend fun prepare(accessItem: Int?, loadEssence: Boolean = true, canContinue: () -> Boolean): Boolean {
        inside = accessItem != null
        phase = Phase.BANK
        return (withTimeoutOrNull(tripTimeout) {
            retryAfterCombat(canContinue) { prepareAtBank(accessItem, loadEssence, canContinue) }
        } == true).also { if (it) phase = Phase.OUTBOUND }
    }

    private suspend fun prepareAtBank(accessItem: Int?, loadEssence: Boolean, canContinue: () -> Boolean): Boolean {
        if (notedId < 0 || !canContinue()) return false
        val loaded = BankFetch.visit(bot, bankRoute, restoreNoteMode = true, allowed = canContinue) {
            val emptied = fetch { takeOffAll(); bankRest() }
            if (!emptied.fetched) return@visit emptied
            // The coins and the notes follow what the bank holds once everything carried and worn is in it.
            val paysFare = altar == Altar.NATURE || altar == Altar.LAW
            val coins = if (paysFare) bot.bank.computeAmountForId(COINS).coerceAtMost(1_000) else 0
            val fare = RuneRunningCoordinator.fare(altar)
            if (paysFare && coins < fare) return@visit BankFetch.Result.NotBanked(listOf(Item(COINS, fare - coins)))
            val load = fetch {
                if (accessItem != null) take(accessItem)
                if (coins > 0) take(COINS, coins)
                if (loadEssence) take(essenceId, BATCH)
            }
            val notes = if (loadEssence) bot.bank.computeAmountForId(essenceId) / BATCH * BATCH else 0
            if (!load.fetched) return@visit load
            if (notes > 0) {
                // Withdraw the notes separately so the loose essence stays in the inventory.
                handler.banking.clickBankingMode(true)
                if (!handler.banking.withdraw(Item(essenceId, notes), canContinue) ||
                    bot.inventory.computeAmountForId(notedId) != notes) {
                    return@visit BankFetch.Result.NotBanked(listOf(Item(essenceId, notes)))
                }
                handler.banking.clickBankingMode(false)
            }
            packTeleports(if (loadEssence) 0 else 2)
            load
        }
        if (!loaded.fetched || !canContinue()) return false
        if (accessItem == altar.tiara && !handler.equipment.equip(altar.tiara)) return false
        equipJewellery()
        return canContinue()
    }

    /**
     * A ring and a neck piece can ride outside the load. Never replace an occupied slot.
     */
    private suspend fun equipJewellery() {
        for (type in TeleportJewellery.entries) {
            val slot = type.chargedSlot(bot.inventory)
            if (slot < 0) continue
            val item = bot.inventory[slot] ?: continue
            val index = item.equipDef?.index ?: continue
            if (bot.equipment[index] == null) handler.equipment.equip(item.id)
        }
    }

    fun hasNotesForLoad(): Boolean = bot.inventory.computeAmountForId(notedId) >= BATCH

    suspend fun nextLoad(): Boolean = withTimeoutOrNull(tripTimeout) {
        if (!hasNotesForLoad() ||
            bot.inventory.computeAmountForId(essenceId) != 0) return@withTimeoutOrNull false
        phase = if (altar == Altar.NATURE) Phase.TO_STORE else Phase.BANK
        val remainingNotes = bot.inventory.computeAmountForId(notedId) - BATCH
        retryAfterCombat {
            if (bot.inventory.computeAmountForId(essenceId) == BATCH) true
            else if (altar == Altar.NATURE) unnoteAtStore()
            else unnoteAtBank(remainingNotes)
        }
    }.let { it == true && bot.inventory.computeAmountForId(essenceId) == BATCH }
        .also { if (it) phase = Phase.RETURNING }

    private suspend fun unnoteAtStore(): Boolean {
        val shop = natureStore ?: return false
        if (handler.shop.travelToShopDuringCombat(shop) == null) return false
        phase = Phase.AT_STORE
        try {
            return shop.unnote(bot, notedId, BATCH)
        } finally {
            bot.overlays.closeWindows()
        }
    }

    private suspend fun unnoteAtBank(remainingNotes: Int): Boolean {
        // The notes past the remaining ones go back for the unnoted load; the access item and fare never do.
        val loaded = BankFetch.visit(bot, bankRoute, restoreNoteMode = true) {
            val load = fetch {
                // Recount partially used pieces with the bank stock before choosing the next pair of legs.
                takeOff(bot.equipment.withIndex().filter { (_, piece) ->
                    piece != null && TeleportJewellery.entries.any { piece.id in it.items }
                }.map { it.index })
                exactly(notedId, remainingNotes)
                take(essenceId, BATCH)
                keep(altar.talisman, altar.tiara, COINS)
                bankRest()
            }
            if (load.fetched) packTeleports()
            load
        }
        if (!loaded.fetched || bot.inventory.computeAmountForId(essenceId) != BATCH) return false
        equipJewellery()
        return true
    }

    /**
     * Packs optional travel items after the load is complete. A player supplying the first
     * order needs room to hand over both coins and noted essence before any delivery.
     */
    private suspend fun BankFetch.Visit.packTeleports(reserve: Int = 0) {
        if (bot.inventory.computeRemainingSize() <= reserve) return
        val stock = BankItems.of(bot)
        if (stock.items.isEmpty()) return
        val target = if (inside) altar.zone.inside else altar.exit
        val store = if (altar == Altar.NATURE) {
            val shop = natureStore ?: return
            handler.shop.sellers(shop).firstOrNull()?.position ?: return
        } else null
        val view = BankWithdrawal.view(bot, stock)
        val costs = WebWalker.resupplyTeleports(bot, target, store, stock, view, reserve).await()
        val items = travelItems(view, costs, reserve)
        if (items.isNotEmpty()) fetch { take(items) }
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

    suspend fun walkToAltar(inside: Boolean): Boolean {
        if (phase != Phase.RETURNING && phase != Phase.AT_ALTAR) phase = Phase.OUTBOUND
        return (withTimeoutOrNull(tripTimeout) {
            retryAfterCombat {
                val target = if (inside) altar.zone.inside else altar.exit
                val radius = if (inside) 3 else 2
                val reached = handler.webWalk(target, radius, attempts = walkAttempts,
                    bank = BankAccess.NONE, fallback = false, onRetry = onRouteRetry).success
                reached && if (inside) PlayerRuneRunningTerms.inside(altar, bot.position)
                else PlayerRuneRunningTerms.outside(altar, bot.position)
            }
        } == true).also { if (it) phase = Phase.AT_ALTAR }
    }

    private val bankRoute = BankFetch.Route.At {
        handler.webWalkToNearestBank(attempts = walkAttempts, fallback = false, onRetry = onRouteRetry)
    }

    companion object {
        /**
         * Fit complete casts or charges, including repeated uses of the same piece.
         */
        internal fun travelItems(view: BankView, costs: List<Spend>, reserve: Int): List<Item> {
            var packed = emptyList<Item>()
            var total = Spend.NONE
            for (cost in costs) {
                val items = total.items.toMutableMap()
                val charges = total.charges.toMutableMap()
                cost.items.forEach { (id, amount) -> items.merge(id, amount, Int::plus) }
                cost.charges.forEach { (key, amount) -> charges.merge(key, amount, Int::plus) }
                val needed = Spend(items, charges)
                val choice = BankWithdrawal.choose(view, Withdrawal(needed, needed), reserve) ?: continue
                packed = choice
                total = needed
            }
            return packed
        }
    }
}
