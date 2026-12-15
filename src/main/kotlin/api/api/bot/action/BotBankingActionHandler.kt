package api.bot.action

import api.bot.Suspendable.naturalDelay
import api.bot.Suspendable.waitFor
import api.bot.SuspendableCondition
import api.bot.bank.BankChoice
import api.bot.bank.BankScope
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.BankWithdrawal
import api.bot.webwalk.walk.WebWalker
import api.bot.zone.SubZone
import api.bot.script.BotScript.ActionSafety
import api.bot.script.recentEscape
import api.predef.*
import api.predef.ext.*
import engine.bank.Banking
import engine.bank.QuestBank
import engine.controllers.Controllers.inWilderness
import game.npc.spawn.wilderness.WildernessCapeNoting
import game.player.item.consume.food.Food
import game.player.item.consume.potion.Potion
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.Position
import io.luna.game.model.Region
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Handles banking actions performed by [bot].
 *
 * Provides higher-level operations for depositing and withdrawing items, locating banks, opening the bank interface, and
 * configuring the bot's withdrawal mode. Banking interactions that use the client interface suspend until the expected
 * inventory, bank, or overlay state changes. Item inputs and bank opening recheck the shared non-combat
 * safety policy after suspension; travel can still carry a combat script away from an attacker.
 *
 * @param bot The bot performing the banking actions.
 * @param handler The parent action handler used for travel, interactions, and supply management.
 * @author lare96
 */
class BotBankingActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    companion object {
        private val unrestrictedBankClick = { true }

        /**
         * Positions of the bank booths used by bots in the home area.
         */
        val HOME_BANK_POSITIONS = listOf(
            Position(3186, 3446),
            Position(3186, 3444),
            Position(3186, 3442),
            Position(3186, 3440),
            Position(3186, 3438),
            Position(3186, 3436),
        )

        /**
         * Lazily resolved bank objects at [HOME_BANK_POSITIONS].
         *
         * The cache is populated the first time it is accessed and shared by all banking handlers. Only objects registered
         * as banking objects by [Banking] are included.
         *
         * @throws IllegalStateException If no banking objects can be resolved from [HOME_BANK_POSITIONS].
         */
        private val homeBanks = HashSet<GameObject>()
            get() {
                if (field.isEmpty()) {
                    for (position in HOME_BANK_POSITIONS) {
                        val gameObject = world.locator
                            .findObjectsOnTile(position) { Banking.bankingObjects.contains(it.id) }
                            .firstOrNull()

                        if (gameObject != null) {
                            field += gameObject
                        }
                    }

                    if (field.isEmpty()) {
                        // Should never happen unless no objects are loaded.
                        throw IllegalStateException("Could not generate home banks!")
                    }
                }
                return field
            }
    }

    /**
     * Chooses a booth of the home bank (see [BankChoice.home]), or a random one while the web isn't there yet.
     *
     * @return A loaded home bank object.
     * @throws IllegalStateException If the home bank objects cannot be resolved.
     */
    fun homeBank(): GameObject =
        BankChoice.home(bot)?.let { BankWithdrawal.resolve(it, bot.world) as? GameObject } ?: homeBanks.random()

    /**
     * Takes the bot to the bank it chooses among those of [scope] (see [BankChoice]), with the web walker, and opens it if
     * [open] is set. Travel may carry a combat script away from an attacker; opening waits for peace.
     *
     * @param scope Which banks the bot may use.
     * @param open Whether to open the bank once there.
     * @param allowed Whether the bot may still open the bank, checked again after each wait.
     * @return The booth or banker that the bot is at, or `null` if it couldn't get to one or, with [open], open it.
     */
    suspend fun visit(scope: BankScope = BankScope.Anywhere, open: Boolean = true,
                      allowed: () -> Boolean = { true }): Entity? {
        if (!ActionSafety.COMBAT.await(bot)) return null
        val result = WebWalker.webWalkToBank(bot, scope, attempts = BotActionHandler.WEB_WALK_ATTEMPTS)
        if (!ActionSafety.COMBAT.await(bot)) return null
        val bank = result.takeIf { it.success }?.bank?.let { BankWithdrawal.resolve(it, bot.world) }
        if (bank == null) {
            bot.log("Could not get to a bank of $scope. ${result.message}")
            return null
        }
        return if (!open || open(bank, allowed = allowed)) bank else null
    }

    /**
     * Loot that can be compressed without consuming food, potions or possible equipment switches.
     * Activity owners exclude their additional required items before requesting an exchange.
     */
    fun wildernessLootIds(): Set<Int> = bot.inventory.filterNotNull().filter {
        it.id !in Food.ID_TO_FOOD && it.id !in Potion.DOSE_TO_POTION &&
            EquipmentDefinition.ALL[it.id].isEmpty && WildernessCapeNoting.noteId(it) != null
    }.mapTo(HashSet()) { it.id }

    /**
     * Lets confident or PKer accounts free space through the native item-on-cape-seller interaction.
     * Only caller-approved item types are exchanged. Travel, item use and confirmation are bounded and recheck
     * safety and activity permission; failure leaves the caller's ordinary home-banking path available.
     */
    suspend fun noteWildernessItems(ids: Set<Int>, canVisit: (Position) -> Boolean = { true },
                                   allowed: () -> Boolean = { true }): Boolean {
        fun permitted() = allowed() && bot.state == EntityState.ACTIVE && bot.inWilderness() &&
            (bot.personality.isConfident || bot.preferences.isPker) && ActionSafety.NON_COMBAT.allows(bot) &&
            !bot.emotions.isNervousAboutHp && canVisit(bot.position)
        if (ids.isEmpty() || !bot.inventory.isFull || !permitted()) return false
        fun usefulIds() = ids.filter { id ->
            val items = bot.inventory.filterNotNull().filter { it.id == id && !it.isDynamic }
            val note = items.firstOrNull()?.let(WildernessCapeNoting::noteId)
            note != null && (items.size > 1 || note in bot.inventory) &&
                bot.inventory.computeAmountForId(note).toLong() + items.size <= Int.MAX_VALUE
        }
        if (usefulIds().isEmpty()) return false
        val merchant = bot.world.locator.findNpcs(bot.position, 128) {
            it.id in WildernessCapeNoting.NPC_IDS && it.position.z == bot.position.z && it.inWilderness() &&
                it.state == EntityState.ACTIVE && it.isAlive && canVisit(it.position) &&
                bot.recentEscape?.avoids(it.position) != true
        }.minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
        fun merchantAvailable() = permitted() && merchant.state == EntityState.ACTIVE && merchant.isAlive &&
            merchant.world === bot.world && bot.world.npcs[merchant.index] === merchant &&
            canVisit(merchant.position) && bot.recentEscape?.avoids(merchant.position) != true
        val beforeSpace = bot.inventory.computeRemainingSize()
        return withTimeoutOrNull(3.minutes) {
            bot.combat.target = null
            if (!handler.interactions.approach(merchant, timeout = 2.minutes, allowOutOfView = true,
                    canContinue = ::merchantAvailable)) return@withTimeoutOrNull false
            for (id in usefulIds()) {
                if (!merchantAvailable()) return@withTimeoutOrNull false
                val item = bot.inventory.firstOrNull { it?.id == id && !it.isDynamic } ?: continue
                val note = WildernessCapeNoting.noteId(item) ?: continue
                val before = bot.inventory.computeAmountForId(note)
                if (!handler.inventory.useItem(id).onNpc(merchant, ::merchantAvailable)) return@withTimeoutOrNull false
                waitFor(3.seconds) { !merchantAvailable() || bot.inventory.computeAmountForId(note) > before }
                if (!merchantAvailable() || bot.inventory.computeAmountForId(note) <= before) return@withTimeoutOrNull false
            }
            bot.inventory.computeRemainingSize() > beforeSpace
        } == true
    }

    /**
     * Deposits [item] from the bot's inventory into the currently open bank.
     *
     * The requested amount is capped to the amount currently held. The corresponding deposit option is used for amounts of
     * 1, 5, 10, or all; other amounts use the deposit-X interface. The action succeeds once the held amount decreases.
     *
     * If the inventory slot exists but reports an amount of zero, the stale slot is cleared and the action succeeds.
     *
     * @param item The item and amount to deposit.
     * @return `true` if the deposit completed or a stale zero-amount slot was cleared.
     */
    suspend fun deposit(item: Item): Boolean {
        if (!ActionSafety.NON_COMBAT.await(bot)) return false
        bot.log("Depositing ${name(item)}.")

        if (!bot.bank.isOpen) {
            // Bank is not open.
            bot.log("Bank isn't open.")
            return false
        }

        val inventoryIndex = bot.inventory.computeIndexForId(item.id)
        if (inventoryIndex == -1) {
            // We don't have the item.
            bot.log("I don't have ${name(item)}.")
            return false
        }

        val existingAmount = bot.inventory.computeAmountForId(item.id)
        if (existingAmount == 0) {
            bot.inventory[inventoryIndex] = null
            return true
        }

        var depositItem = item
        if (depositItem.amount > existingAmount) {
            depositItem = depositItem.withAmount(existingAmount)
        }

        val amount = depositItem.amount
        val clickWidget = when {
            amount == 1 -> 1
            amount == 5 -> 2
            amount == 10 -> 3
            item.amount > existingAmount -> 4
            else -> 5
        }

        // Unsuspend when the inventory amount changes.
        val depositCond = SuspendableCondition {
            bot.inventory.computeAmountForId(item.id) < existingAmount
        }

        if (clickWidget != 5) {
            // Click deposit 1, 5, 10, or all.
            bot.output.sendItemWidgetClick(clickWidget, inventoryIndex, 5064, depositItem.id)
            bot.log("Clicking deposit option $clickWidget.")
            return depositCond.submit().await()
        }

        // Click deposit X.
        val amountCond = SuspendableCondition {
            NumberInput::class in bot.overlays
        }

        bot.output.sendItemWidgetClick(5, inventoryIndex, 5064, depositItem.id)

        // Wait until amount input interface is open.
        if (amountCond.submit().await()) {
            if (!ActionSafety.NON_COMBAT.await(bot) || !bot.bank.isOpen || NumberInput::class !in bot.overlays) return false
            bot.log("Entering amount (${depositItem.amount}).")
            bot.output.enterAmount(depositItem.amount)
            return depositCond.submit().await()
        }

        bot.log("Could not open enter amount interface.")
        return false
    }

    /**
     * Deposits the bot's entire inventory stack of [id].
     *
     * @param id The item id to deposit.
     * @return `true` if the deposit succeeds.
     */
    suspend fun depositAll(id: Int): Boolean {
        return deposit(Item(id, Int.MAX_VALUE))
    }

    /**
     * Deposits all carried items except those whose ids are contained in [except].
     *
     * The bank must already be open. Existing stacks are merged first; a confirmed slot shortage permits one bounded
     * bank-maintenance visit while excluded items remain protected. Other interaction failures return without cleanup.
     *
     * @param except Item ids that should remain in the inventory.
     * @return `true` if no items other than those in [except] remain.
     */
    suspend fun depositInventory(except: Set<Int> = emptySet()): Boolean {
        return BotBankSpace.depositInventory(bot, handler, except)
    }

    /**
     * Withdraws [item] from the currently open bank.
     *
     * The requested amount is capped to the amount currently banked. The corresponding withdrawal option is used for
     * amounts of 1, 5, 10, or all; other amounts use the withdraw-X interface. The action succeeds once the banked amount
     * decreases.
     *
     * @param item The item and amount to withdraw.
     * @return `true` if the withdrawal succeeds.
     */
    suspend fun withdraw(item: Item): Boolean = withdraw(item) { true }

    /**
     * Rechecks the owning activity before native withdrawal inputs, including after an amount dialogue opens.
     */
    suspend fun withdraw(item: Item, allowed: () -> Boolean): Boolean {
        if (!allowed() || !ActionSafety.NON_COMBAT.await(bot) || !allowed()) return false
        bot.log("Withdrawing ${name(item)}.")

        if (!bot.bank.isOpen) {
            // Bank is not open.
            bot.log("Bank isn't open.")
            return false
        }

        val bankIndex = bot.bank.computeIndexForId(item.id)
        if (bankIndex == -1) {
            // We don't have the item.
            bot.log("I don't have ${name(item)}.")
            return false
        }

        val existingAmount = bot.bank.computeAmountForId(item.id)

        var withdrawItem = item
        if (withdrawItem.amount > existingAmount) {
            withdrawItem = withdrawItem.withAmount(existingAmount)
        }

        val amount = withdrawItem.amount
        val clickWidget = when {
            amount == 1 -> 1
            amount == 5 -> 2
            amount == 10 -> 3
            item.amount > existingAmount -> 4
            else -> 5
        }

        val withdrawCond = SuspendableCondition {
            bot.bank.computeAmountForId(item.id) < existingAmount
        }

        if (clickWidget != 5) {
            // Withdraw 1, 5, 10, or all.
            bot.log("Clicking withdraw option $clickWidget.")
            if (!allowed() || !bot.bank.isOpen || !ActionSafety.NON_COMBAT.allows(bot)) return false
            bot.output.sendItemWidgetClick(clickWidget, bankIndex, 5382, withdrawItem.id)
            return withdrawCond.submit().await() && allowed()
        }

        val amountCond = SuspendableCondition {
            NumberInput::class in bot.overlays
        }

        if (!allowed() || !bot.bank.isOpen || !ActionSafety.NON_COMBAT.allows(bot)) return false
        bot.output.sendItemWidgetClick(5, bankIndex, 5382, withdrawItem.id)

        // Wait until amount input interface is open.
        if (amountCond.submit().await()) {
            if (!allowed() || !ActionSafety.NON_COMBAT.await(bot) || !allowed() ||
                !bot.bank.isOpen || NumberInput::class !in bot.overlays) return false
            bot.log("Entering amount (${withdrawItem.amount}).")
            bot.output.enterAmount(withdrawItem.amount)
            return withdrawCond.submit().await() && allowed()
        }

        bot.log("Could not open enter amount interface.")
        return false
    }

    /**
     * Withdraws real unnoted stock and verifies the exact received quantity within one short operation.
     * Ordinary trading withdrawals retain their chosen note mode through the existing overload.
     */
    suspend fun withdrawUnnoted(item: Item, allowed: () -> Boolean = { true }): Boolean {
        fun permitted() = allowed() && bot.state == EntityState.ACTIVE &&
            !bot.client.isPendingLogout && ActionSafety.NON_COMBAT.allows(bot)
        if (!ItemDefinition.isIdValid(item.id) || item.itemDef.isNoted || item.amount < 1 ||
            !permitted() || !bot.bank.isOpen) return false
        val quantity = minOf(item.amount, bot.bank.computeAmountForId(item.id))
        if (quantity < 1) return false
        val before = bot.inventory.computeAmountForId(item.id).toLong()
        return withTimeoutOrNull(5.seconds) {
            clickBankingMode(false)
            withdraw(Item(item.id, quantity), ::permitted) && permitted() &&
                bot.inventory.computeAmountForId(item.id).toLong() - before == quantity.toLong()
        } == true
    }

    /**
     * Withdraws the entire bank stack of [id].
     *
     * @param id The item id to withdraw.
     * @return `true` if the withdrawal succeeds.
     */
    suspend fun withdrawAll(id: Int): Boolean {
        return withdraw(Item(id, Int.MAX_VALUE))
    }

    /**
     * Withdraws every item in [items].
     *
     * If the inventory cannot currently hold all requested items, it is deposited first. All withdrawals are attempted even
     * if an earlier withdrawal fails.
     *
     * @param items The items and amounts to withdraw.
     * @return `true` if every requested withdrawal succeeds.
     */
    suspend fun withdrawAll(items: List<Item>): Boolean {
        if (!bot.inventory.hasSpaceForAll(items)) {
            depositInventory()
        }

        var success = true
        for (it in items) {
            if (!withdraw(it)) {
                success = false
            }
        }
        return success
    }

    /**
     * Attempts to withdraw each item in [items].
     *
     * If the inventory cannot currently hold all requested items, it is deposited first. Every item is attempted regardless
     * of whether another withdrawal succeeds or fails.
     *
     * @param items The items and amounts to attempt to withdraw.
     * @return `true` if at least one withdrawal succeeds.
     */
    suspend fun withdrawAny(items: List<Item>): Boolean {
        if (!bot.inventory.hasSpaceForAll(items)) {
            depositInventory()
        }

        var success = false
        for (it in items) {
            if (withdraw(it)) {
                success = true
            }
        }
        return success
    }

    /**
     * Attempts to withdraw up to [amount] food items from the bot's bank.
     *
     * Food is selected in bank order when its heal amount is within [minimumHeal] and [maximumHeal]. Multiple food stacks may
     * be selected until the requested amount is satisfied or no more matching food remains.
     *
     * When [retry] is enabled and no food matches the requested heal range, the bank is scanned again without heal
     * restrictions.
     *
     * @param amount The number of food items to withdraw.
     * @param minimumHeal The minimum permitted heal amount.
     * @param maximumHeal The maximum permitted heal amount.
     * @param retry Whether to retry using any available food if the preferred heal range produces no matches.
     * @return `true` if at least one food withdrawal succeeds.
     */
    suspend fun withdrawAnyFood(
        amount: Int,
        minimumHeal: Int = 0,
        maximumHeal: Int = Int.MAX_VALUE,
        retry: Boolean = true
    ): Boolean {
        var currentAmount = amount.coerceAtLeast(1)

        fun resolveWithdrawList(min: Int, max: Int): List<Item> {
            val withdraw = ArrayList<Item>()

            for (item in bot.bank) {
                if (currentAmount < 1) {
                    break
                }

                if (item == null) {
                    continue
                }

                val food = Food.ID_TO_FOOD[item.id]
                if (food != null && food.heal >= min && food.heal <= max) {
                    // Withdraw as much as possible from this stack, then keep searching if more food is still needed.
                    val withdrawAmount = item.amount.coerceAtMost(currentAmount)
                    currentAmount -= withdrawAmount
                    withdraw += Item(item.id, withdrawAmount)
                }
            }
            return withdraw
        }

        var withdraw = resolveWithdrawList(minimumHeal, maximumHeal)
        if (retry && withdraw.isEmpty() && (minimumHeal != 0 || maximumHeal != Int.MAX_VALUE)) {
            currentAmount = amount
            withdraw = resolveWithdrawList(0, Int.MAX_VALUE)
        }

        var success = false
        for (item in withdraw) {
            if (withdraw(item)) {
                success = true
            }
        }
        return success
    }

    /**
     * Sets whether bank withdrawals should produce noted items.
     *
     * The setting is only changed while the bank is open.
     *
     * @param noted `true` to withdraw items as notes, or `false` to withdraw them normally.
     */
    fun clickBankingMode(noted: Boolean) {
        bot.varpManager.setValue(PersistentVarp.WITHDRAW_AS_NOTE, if (noted) 1 else 0)
    }

    /**
     * Finds and travels to an accessible bank, the one the bot chooses (see [BankChoice]).
     *
     * Bots already in [SubZone.HOME] use a booth of the home bank. Otherwise, the bot web-walks to the bank it chooses, which
     * is near the cheapest trip. If that fails, the bot attempts to travel home and use a home bank as a fallback.
     *
     * @return The selected bank entity, or `null` if no bank can be obtained.
     */
    suspend fun travelToNearestBank(): Entity? {
        if (!ActionSafety.COMBAT.await(bot)) return null
        bot.log("Travelling to nearest bank.")

        if (SubZone.HOME in bot.subZones) {
            return visit(BankScope.Home, open = false) ?: if (ActionSafety.COMBAT.await(bot)) homeBank() else null
        }

        bot.log("Web-walking to the nearest bank.")
        val bank = visit(BankScope.Anywhere, open = false)
        if (!ActionSafety.COMBAT.await(bot)) return null
        if (bank != null) {
            return bank
        }

        // Travel home, then use home bank. A walk to a bank doesn't stop at a bank for what the walk needs.
        bot.log("Trying to travel home for a bank.")
        if (handler.webWalkTo(zone = SubZone.HOME, bank = BankAccess.NONE)) {
            return homeBank()
        }

        bot.log("Cannot travel or find a bank.")
        return null
    }

    /**
     * Travels to a bank and attempts to open it.
     *
     * Returns immediately if the bank is already open. Otherwise, uses [travelToNearestBank] to find a bank and opens it
     * with [open].
     *
     * @return `true` if the bank was already open or the direct-open fallback was executed.
     */
    suspend fun travelToBankOpen(): Boolean {
        if (bot.bank.isOpen) {
            return ActionSafety.NON_COMBAT.await(bot) && bot.bank.isOpen
        }
        val bank = travelToNearestBank()
        return bank != null && open(bank)
    }

    /**
     * Opens a bank that the bot is at, a booth or a banker, by interacting with it.
     *
     * Returns immediately if the bank is already open. Regular booths retain their direct-open fallback after a safe
     * interface timeout. Quest banks and NPCs require their native bank window. A bank that opens is the one the bot goes
     * back to first (see [BankChoice.opened]).
     *
     * @param bank The booth or banker.
     * @return `true` if the bank opened, or an object's safe direct-open fallback was executed.
     */
    suspend fun open(bank: Entity, local: Boolean = false,
                     allowed: () -> Boolean = unrestrictedBankClick): Boolean =
        clickAndRemember(bank, local, requireNative = false, allowed = allowed)

    /**
     * Opens a bank through its normal interaction and requires the native bank window before the caller continues.
     */
    internal suspend fun openNative(bank: Entity, allowed: () -> Boolean = unrestrictedBankClick): Boolean =
        clickAndRemember(bank, local = false, requireNative = true, allowed = allowed)

    private suspend fun clickAndRemember(bank: Entity, local: Boolean, requireNative: Boolean,
                                         allowed: () -> Boolean): Boolean {
        val wasOpen = bot.bank.isOpen
        val opened = click(bank, local, requireNative, allowed)
        if (opened && !wasOpen && bot.bank.isOpen) BankChoice.opened(bot, bank)
        return opened
    }

    private suspend fun click(bank: Entity, local: Boolean, requireNative: Boolean, allowed: () -> Boolean): Boolean {
        if (!allowed() || !ActionSafety.NON_COMBAT.await(bot)) return false
        val questBank = (bank as? GameObject)?.let { QuestBank.forObject(it.id) }
        if (questBank?.passes(bot) == false) return false
        if (bot.bank.isOpen) {
            return true
        }
        bot.naturalDelay()
        if (!ActionSafety.NON_COMBAT.await(bot) || !allowed()) return false
        bot.log("Opening bank.")
        val chest = (bank as? GameObject)?.def()?.takeIf { it.name.equals("Bank chest", ignoreCase = true) }
        val option = when (bank) {
            is GameObject -> questBank?.option ?: if (chest == null) 2 else {
                listOf("Use-quickly", "Bank", "Open", "Use").firstNotNullOfOrNull { action ->
                    chest.actions.take(5).indexOfFirst { it.equals(action, ignoreCase = true) }
                        .takeIf { it >= 0 }?.plus(1)
                } ?: return false
            }
            // Native bankers register npc2; interaction 3 is attack, regardless of the cache action index.
            is Npc -> when {
                bankerAvailable(bank) -> 2
                bank.id !in Banking.bankingNpcs -> return clickBank(bank, local, allowed)
                else -> return false
            }
            else -> throw IllegalStateException("Invalid bank entity type.")
        }
        val permitted = { allowed() && questBank?.passes(bot) != false }
        val interacted = when {
            local -> handler.interactions.interactLocally(option, bank, allowed = permitted)
            questBank == null && allowed === unrestrictedBankClick -> handler.interactions.interact(option, bank)
            else -> handler.interactions.interact(option, bank, permitted)
        }
        if (!ActionSafety.NON_COMBAT.await(bot) || !permitted()) return false
        if (interacted) {
            if (bank is Npc && !bankerAvailable(bank, requireReach = true)) return false
            waitFor(if (requireNative) 5.seconds else 3.seconds) {
                bot.bank.isOpen || !permitted() ||
                    bank is Npc && !bankerAvailable(bank, requireReach = true)
            }
            if (!ActionSafety.NON_COMBAT.await(bot) || !permitted()) return false
            if (bank is Npc) return bot.bank.isOpen && bankerAvailable(bank, requireReach = true)
            if (questBank != null) return bot.bank.isOpen && questBank.passes(bot)
            if (requireNative || chest != null) return bot.bank.isOpen
            if (!bot.bank.isOpen) {
                bot.bank.open()
            }
            return true
        }
        bot.log("Could not interact with $bank.")
        return false
    }

    /**
     * Opens the bank of an NPC that keeps one but isn't a native banker, such as Arnold at the Piscatoris Fishing Colony,
     * with its "Bank" option.
     */
    private suspend fun clickBank(npc: Npc, local: Boolean, allowed: () -> Boolean): Boolean {
        // Match the 377 client's packet mapping. Cache slot 1 sends the attack event.
        val option = when (npc.def().actions.indexOfFirst { it.equals("Bank", ignoreCase = true) }) {
            0 -> 1
            2 -> 2
            3 -> 4
            4 -> 5
            else -> return false
        }
        val permitted = {
            allowed() && ActionSafety.NON_COMBAT.allows(bot) && npc.world === bot.world &&
                npc.state == EntityState.ACTIVE && npc.isAlive && bot.world.npcs[npc.index] === npc
        }
        if (!permitted()) return false
        val clicked = if (local) handler.interactions.interactLocally(option, npc, allowed = permitted)
                      else handler.interactions.interact(option, npc, permitted)
        if (!clicked) return false
        waitFor(5.seconds) { bot.bank.isOpen || !permitted() }
        return permitted() && bot.bank.isOpen
    }

    /**
     * Rechecks the native banker's identity and live registration after suspended work. Only arrival checks require
     * reach here; the ordinary interaction handler still owns approaching and sending the bank click.
     */
    private fun bankerAvailable(npc: Npc, requireReach: Boolean = false): Boolean =
        npc.world === bot.world && BankWithdrawal.isBanker(npc) && bot.world.npcs[npc.index] === npc &&
            (!requireReach || bot.world.collisionManager.reached(bot, npc, Banking.BANKER_POLICY))

    /**
     * Travels to a bank, opens it, and withdraws every item in [items].
     *
     * If the inventory cannot hold all requested items, its current contents are deposited first. All requested withdrawals
     * are attempted even if one fails.
     *
     * @param items The items and amounts to withdraw.
     * @return `true` if the bank opens and every requested withdrawal succeeds.
     */
    suspend fun travelToBankWithdraw(items: List<Item>): Boolean {
        if (travelToBankOpen()) {
            if (!bot.inventory.hasSpaceForAll(items)) {
                depositInventory()
            }

            var success = true
            for (it in items) {
                if (!withdraw(it)) {
                    success = false
                }
            }
            return success
        }
        return false
    }

    /**
     * Travels to a bank, opens it, and deposits every item in [items].
     *
     * All requested deposits are attempted even if one fails.
     *
     * @param items The items and amounts to deposit.
     * @return `true` if the bank opens and every requested deposit succeeds.
     */
    suspend fun travelToBankDeposit(items: List<Item>): Boolean {
        if (travelToBankOpen()) {
            var success = true

            for (it in items) {
                if (!deposit(it)) {
                    success = false
                }
            }
            return success
        }
        return false
    }

    /**
     * Travels to a bank, opens it, and deposits the bot's entire inventory.
     *
     * @return `true` if the bank opens and the inventory is successfully deposited.
     */
    suspend fun travelToBankDepositAll(): Boolean {
        if (travelToBankOpen()) {
            return depositInventory()
        }
        return false
    }
}
