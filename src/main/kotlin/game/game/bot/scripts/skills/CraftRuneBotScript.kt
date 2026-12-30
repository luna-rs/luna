package game.bot.scripts.skills

import api.bot.action.trading.BotTradeIntentions
import api.bot.Suspendable.naturalDecisionDelay
import api.bot.Suspendable.waitFor
import api.bot.Suspendable.delay
import api.bot.action.PkRiskBudget
import api.bot.bank.BankFetch
import api.bot.webwalk.plan.BankAccess
import api.bot.webwalk.walk.crossing.AbyssCrossing
import api.bot.webwalk.walk.crossing.AltarCrossing
import api.bot.script.BotAim
import api.bot.script.ProductionMode
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.bot.zone.Zone
import api.combat.death.PlayerDeathItems
import io.luna.game.model.mob.bot.Bot
import api.bot.script.BotScriptData
import api.bot.script.InventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import engine.bot.coordinator.RuneRunningCoordinator
import engine.bot.coordinator.skill.BotProductionPlanner
import engine.bot.coordinator.skill.RunecraftingScriptFactory
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.RunecraftingStage
import engine.bot.coordinator.RuneRunningCoordinator.Route
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.bot.gear.BotGearLocator
import engine.controllers.Controllers.inWilderness
import game.content.abyss.*
import game.content.sailing.Entrana
import game.player.item.consume.food.Food
import api.bot.script.ProductionPlan
import game.skill.mining.Pickaxe
import game.skill.woodcutting.cutTree.Axe
import game.skill.runecrafting.craftRune.CraftableRune
import game.skill.runecrafting.enterAltar.Altar
import game.skill.runecrafting.essencePouch.EssencePouch
import io.luna.game.model.item.Item
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.GroundItem
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.Luna
import io.luna.game.model.`object`.GameObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

/**
 * Crafts runes at a specific Runecrafting altar.
 *
 * It packs essence and enters with a worn tiara or a carried talisman, then interacts with the inside altar until the
 * inventory and owned, level-eligible essence pouches run out of essence. Pouches are filled through their native item
 * options at the bank, followed by another loose-essence withdrawal. Their contents remain native persisted player
 * attributes, so pausing or restarting never fabricates, clears, or duplicates stored essence.
 *
 * @param bot The bot running this script.
 * @param altar The altar this script crafts runes at.
 * @param duration How long this script should run before completing normally.
 * @param viaAbyss Whether trips use the native Wilderness mage, an outer-ring passage and an altar rift. This mode
 * banks worn gear, carries owned food/tools, budgets the forced skull and prayer drain, and repairs pouches en route.
 * @param profit Whether new essence purchases and bank trips require a positive guide-price margin.
 * @author lare96
 */
class CraftRuneBotScript(bot: Bot, val altar: Altar, duration: Duration, val viaAbyss: Boolean = false,
                         val profit: Boolean = false) :
    InventoryBotScript(bot, duration, mutableListOf(altar.zone)) {

    companion object {

        /**
         * The item id for normal rune essence.
         */
        const val RUNE_ESSENCE = 1436

        /**
         * The item id for pure essence.
         */
        const val PURE_ESSENCE = 7936

        /**
         * Selects the essence the native trip can consume, including compatible contents in owned, level-eligible
         * pouches. Higher runes require pure essence; lower runes retain their normal-essence-first preference.
         * The factory uses the same selection when estimating profit, without generating or emptying supplies.
         */
        internal fun compatibleEssence(bot: Bot, rune: CraftableRune): Int? {
            fun available(id: Int): Boolean {
                val stored = EssencePouch.entries.filter {
                    it.level <= bot.runecrafting.staticLevel && it.isOwnedBy(bot) && bot.attributes()[it.essenceId] == id
                }.sumOf { bot.attributes()[it.essence].toLong() }
                return bot.itemTracker.count(id).toLong() + stored > 0
            }
            return when {
                rune.level > 20 -> PURE_ESSENCE.takeIf { available(it) }
                available(RUNE_ESSENCE) -> RUNE_ESSENCE
                available(PURE_ESSENCE) -> PURE_ESSENCE
                else -> null
            }
        }

        /**
         * Uses owned essence first, then prefers the cheapest executable quote for a compatible essence.
         */
        internal fun essenceForPurchase(bot: Bot, rune: CraftableRune): Int {
            compatibleEssence(bot, rune)?.let { return it }
            if (rune.level > 20) return PURE_ESSENCE
            val runePrice = BotProductionPlanner.runeSupply(bot, RUNE_ESSENCE)?.unitPrice ?: Long.MAX_VALUE
            val purePrice = BotProductionPlanner.runeSupply(bot, PURE_ESSENCE)?.unitPrice ?: Long.MAX_VALUE
            return if (purePrice < runePrice) PURE_ESSENCE else RUNE_ESSENCE
        }

        /**
         * Compares the selected essence against native multiple-rune output, without treating guide prices as sales.
         */
        internal fun profitable(bot: Bot, rune: CraftableRune, essence: Int): Boolean =
            bot.world.economy.getPrice(rune.id).coerceAtLeast(0).toDouble() * rune.outputMultiplier(bot.runecrafting.level) >
                bot.world.economy.getPrice(essence).coerceAtLeast(0)

        /**
         * Serializable data for restoring a [CraftRuneBotScript].
         *
         * This stores the selected [altar] and the shared production retry state. Older saves default the counters to zero.
         *
         * @author lare96
         */
        class CraftRuneData : InventoryScriptData() {

            /**
             * The altar this script should craft runes at.
             */
            var altar = Altar.AIR

            /**
             * The chosen entrance persists across pauses and logouts; older saves retain ordinary altar trips.
             */
            var viaAbyss = false

            /**
             * Profit checks survive pauses and restoration instead of following another coordinator's last mode.
             */
            var profit = false

            /**
             * Carries the one-alternative limit across logout and restoration.
             */
            var usedAlternative = false
            var renewed = false

            override fun load(data: JsonObject) {
                super.load(data)
                altar = Altar.valueOf(data.get("altar").asString)
                viaAbyss = data.get("viaAbyss")?.asBoolean ?: false
                profit = data.get("profit")?.asBoolean ?: false
                renewed = data.get("renewed")?.asBoolean ?: false
                usedAlternative = data.get("usedAlternative")?.asBoolean ?: false
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("altar", altar.name)
                data.addProperty("viaAbyss", viaAbyss)
                data.addProperty("profit", profit)
                if (renewed) data.addProperty("renewed", true)
                data.addProperty("usedAlternative", usedAlternative)
            }
        }
    }

    /**
     * Creates a rune-crafting script from saved script data.
     *
     * @param bot The bot running this script.
     * @param data The saved rune-crafting script data.
     */
    constructor(bot: Bot, data: CraftRuneData) : this(bot, data.altar, data.duration, data.viaAbyss, data.profit) {
        restoreInventoryState(data)
        renewed = data.renewed
        usedAlternative = data.usedAlternative
    }

    override val trainingSkill = SKILL_RUNECRAFTING

    override val verifiedProductionWithdrawals = true

    override val actionSafety = if (viaAbyss) ActionSafety.COMBAT else ActionSafety.NON_COMBAT

    override val allowsCombatResponse: Boolean get() = !viaAbyss

    override fun allowsLoot(item: GroundItem): Boolean = !viaAbyss

    /**
     * Native attack suppression is retained during pauses and restored when this activity finally exits.
     */
    private var guardsInstalled = false
    private var previousCombatDisabled = false

    /**
     * Only dialogues opened for the Dark Mage belong to this script's cleanup.
     */
    private var ownsDialogue = false

    private var checkedRuneRunning = false

    override suspend fun beforeInventoryInit(): Boolean {
        if (!checkedRuneRunning && (productionPlan?.training ?: !profit)) {
            checkedRuneRunning = true
            RuneRunningCoordinator.beforeTraining(bot)?.let { request ->
                bot.scriptStack.pushHead(request)
                return false
            }
        }
        if (viaAbyss) {
            if (!guardsInstalled) {
                previousCombatDisabled = bot.combat.isDisabled
                bot.combat.isDisabled = true
                guardsInstalled = true
            }
            bot.combat.target = null
            if ((inAbyss() || bot.inWilderness() || bot.combat.inCombat()) && !retreat()) return false
        }
        recordPurchase()
        return prepareEssence()
    }

    private var essenceBeforeAcquisition: Long? = null
    /** The essence bought for the plan; by [finish], a chained plan has already moved on to its next recipe. */
    private var acquiredEssence = -1
    private var purchaseRecorded = false
    private var altarRecorded = false
    private var craftRecorded = false
    private var usedAlternative = false
    private var renewed = false
    private var withdrawalRecorded = false

    override fun inventorySupplyInitAllowed(resumed: Boolean): Boolean {
        if (productionPlan != null && !resumed) BotProductionMetrics.recordRunecrafting(RunecraftingStage.STARTED)
        return true
    }

    override fun expiredProduction(plan: ProductionPlan) {
        if (plan.completedOperations > 0 || plan.remainingOperations <= 0) return
        BotProductionMetrics.recordRunecrafting(RunecraftingStage.EXPIRED_UNUSED)
        if (renewed || !plan.training || plan.mode != null || plan.saleGuard != null ||
            plan.stockGoal != null || plan.spentCoins > 0L ||
            BotAim.ownsStep(bot, this) || bot.scriptStack.current() !== this || isPaused() || !isActionSafe() ||
            bot.inWilderness() || inAbyss()) return
        val rune = CraftableRune.ALTAR_TO_RUNE[altar] ?: return
        if (rune.id !in plan.recipe.products) return
        val remaining = remainingDuration().coerceAtMost(1_200.seconds)
        if (remaining < 180.seconds) return
        // This is a fresh owned-only trip. Never renew an order, a purchase allowance or the expired deadline.
        renewed = true
        val trip = RunecraftingScriptFactory.resumeEssence(bot, rune, remaining, true, null) ?: return
        trip.renewed = true
        bot.scriptStack.softPushHead(trip)
        BotProductionMetrics.recordRunecrafting(RunecraftingStage.OWNED_RETRY)
    }

    private fun carriedAndBankedEssence(id: Int): Long =
        bot.inventory.computeAmountForId(id).toLong() + bot.bank.computeAmountForId(id)

    override fun onPlannedAcquisition(plan: ProductionPlan) {
        if (essenceBeforeAcquisition != null) return
        acquiredEssence = plan.recipe.materials.keys.single()
        essenceBeforeAcquisition = carriedAndBankedEssence(acquiredEssence)
        BotProductionMetrics.recordRunecrafting(RunecraftingStage.ACQUISITION)
    }

    private fun recordPurchase() {
        val plan = productionPlan ?: return
        val before = essenceBeforeAcquisition ?: return
        if (!purchaseRecorded && (plan.spentCoins > 0L) &&
            carriedAndBankedEssence(acquiredEssence) > before) {
            purchaseRecorded = true
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.PURCHASE)
        }
    }

    override fun prepareMissingPlannedSupplies(plan: ProductionPlan): Boolean {
        if (BotAim.ownsStep(bot, this)) return false
        if (tryAlternative(plan)) return true
        if (plan.saleGuard != null || bot.inWilderness() || inAbyss() || !isActionSafe() || isPaused() || isTerminated())
            return false
        val craftingRune = rune ?: return false
        if (compatibleEssence(bot, craftingRune) != null) return false
        val gathering = RunecraftingScriptFactory.essenceRestock(bot, bot.runecrafting.staticLevel,
            remainingDuration(), plan.training, plan.mode,
            if (plan.mode == ProductionMode.PRODUCTION) mapOf(craftingRune.id to plan.remainingOperations) else emptyMap(),
            preferredRune = craftingRune) ?: return false
        gathering.trainingGoal = trainingGoal
        bot.scriptStack.softPushHead(gathering)
        stop()
        return true
    }

    private fun tryAlternative(plan: ProductionPlan, altarUnavailable: Boolean = false): Boolean {
        if (BotAim.ownsStep(bot, this)) return false
        if (plan.saleGuard != null || plan.completedOperations > 0 || !plan.recipe.key.startsWith("runecraft:") ||
            usedAlternative || bot.inWilderness() || inAbyss() || !isActionSafe() || isPaused() || isTerminated() ||
            plan.deadline <= System.currentTimeMillis()) return false
        val alternative = RunecraftingScriptFactory.alternative(bot, plan, remainingDuration(), altarUnavailable) ?: return false
        usedAlternative = true
        alternative.renewed = renewed
        alternative.usedAlternative = true
        BotProductionMetrics.recordRunecrafting(RunecraftingStage.ALTERNATIVE)
        bot.scriptStack.softPushHead(alternative)
        stop()
        return true
    }

    /**
     * Buys a useful carried batch through normal wanted-item acquisition, bounded by the remaining session and one
     * shared two-minute deadline. Actual partial stock or native pouch contents can still supply a final trip.
     */
    internal suspend fun prepareEssence(): Boolean {
        val craftingRune = CraftableRune.ALTAR_TO_RUNE[altar] ?: return false
        productionPlan?.let { plan ->
            return plan.recipe.materials.any { (id, amount) ->
                bot.bank.computeAmountForId(id).toLong() + bot.inventory.computeAmountForId(id) >= amount
            }
        }
        if (ownedSuppliesOnly) return compatibleEssence(bot, craftingRune) != null
        val remaining = remainingDuration()
        if (remaining <= Duration.ZERO || productionRetriesExhausted() || isPaused() || isTerminated() ||
            bot.state != EntityState.ACTIVE ||
            bot.runecrafting.level < craftingRune.level || !isActionSafe(ActionSafety.NON_COMBAT) ||
            bot.inWilderness() || inAbyss()) return false
        val chosen = essenceForPurchase(bot, craftingRune)
        val pouchSlots = EssencePouch.entries.count {
            it.level <= bot.runecrafting.staticLevel && it.isOwnedBy(bot) &&
                (bot.attributes()[it.essence] == 0 || bot.attributes()[it.essenceId] == chosen) &&
                (viaAbyss || it.capacity(bot.attributes()[it.wear]) > 0)
        }
        val reserved = if (viaAbyss) abyssSupplies().sumOf { it.amount } else if (ownsTiara()) 0 else 1
        if (isTerminated()) return false
        val capacity = (bot.inventory.capacity() - 1 - reserved - pouchSlots).coerceAtLeast(1)
        fun owned(id: Int) = bot.bank.computeAmountForId(id).toLong() + bot.inventory.computeAmountForId(id)
        withTimeoutOrNull(minOf(120_000L, remaining.inWholeMilliseconds)) {
            val alternatives = if (craftingRune.level > 20) listOf(chosen)
                else listOf(chosen, if (chosen == RUNE_ESSENCE) PURE_ESSENCE else RUNE_ESSENCE)
            for (id in alternatives) {
                if (isPaused() || isTerminated() || bot.state != EntityState.ACTIVE ||
                    !isActionSafe(ActionSafety.NON_COMBAT) || bot.inWilderness() || inAbyss()) break
                if (profit && !profitable(bot, craftingRune, id)) continue
                val target = minOf(capacity, bot.preferences.getWantedItem(id)?.target()?.coerceAtLeast(1) ?: 1_000)
                if (owned(id) < target) {
                    BotTradeIntentions.recordStockTarget(bot, id, target)
                    handler.shop.obtainWantedItem(id, target)
                }
                if (compatibleEssence(bot, craftingRune) != null) break
            }
        }
        val actual = compatibleEssence(bot, craftingRune) ?: return false
        return !isPaused() && !isTerminated() && bot.state == EntityState.ACTIVE &&
            isActionSafe(ActionSafety.NON_COMBAT) && !bot.inWilderness() && !inAbyss() &&
            remainingDuration() > Duration.ZERO && (!profit || profitable(bot, craftingRune, actual))
    }

    override suspend fun equipment(): BotGearLocator? {
        if (viaAbyss) {
            if (!BankFetch.depositAll(bot, worn = true).fetched) stop()
            return null
        }
        return super.equipment()?.also {
            if (ownsTiara()) it.equipment[Equipment.HEAD] = altar.tiara
        }
    }

    /**
     * Whether the bot has this altar's tiara available to equip during gear preparation.
     */
    private fun ownsTiara(): Boolean = bot.itemTracker.contains(altar.tiara)

    /**
     * The cached inside altar object.
     *
     * This is resolved from [CraftableRune.insideAltarObject] and cleared when the script is paused.
     */
    private var altarObject: GameObject? = null
    private var runnerOffer: Route? = null

    /**
     * The rune being crafted by this script.
     *
     * This is resolved from [altar] during banking so execution can use the matching inside altar object.
     */
    private var rune: CraftableRune? = null

    /**
     * The single essence type selected for this trip, including compatible contents already held in owned pouches.
     */
    private var essence: Int? = null

    /**
     * Pouches selected afresh at each bank visit; no pouch or contents are generated for this activity.
     */
    private var pouches: List<EssencePouch> = emptyList()

    /**
     * Prevents banking between altar batches while any carried pouch still contains usable essence.
     */
    private fun hasEssence(): Boolean = essence?.let { id ->
        bot.inventory.contains(id) || pouches.any { pouch ->
            pouch.ids.any { bot.inventory.contains(it) } && bot.attributes()[pouch.essenceId] == id &&
                    bot.attributes()[pouch.essence] > 0
        }
    } == true

    override fun withdraw(): List<Item> = tripSupplies(tiaraAvailable = ownsTiara(), slots = bot.inventory.capacity())

    override fun bankWithdraw(): List<Item> = tripSupplies(tiaraAvailable = bot.equipment[Equipment.HEAD]?.id == altar.tiara,
        slots = bot.inventory.computeRemainingSize())

    /**
     * Startup can count a banked tiara because gear preparation runs before packing the actual trip.
     * If that equip attempt fails, the withdrawal instead reserves space for the talisman.
     *
     * @param slots The whole inventory at startup, before the trip's deposit. At the bank, the slots the deposit left
     * free beside what the trip kept, such as the jungle cure and fare coins.
     */
    private fun tripSupplies(tiaraAvailable: Boolean, slots: Int): List<Item> {
        rune = CraftableRune.ALTAR_TO_RUNE[altar]
        val craftingRune = rune
        if (craftingRune == null || bot.runecrafting.level < craftingRune.level) {
            bot.log("No rune mapping for altar [$altar].")
            stop()
            return listOf()
        }

        essence = productionPlan?.recipe?.materials?.keys?.singleOrNull() ?: compatibleEssence(bot, craftingRune)

        if (essence == null) {
            bot.log("No valid essence available for $craftingRune.")
            stop()
            return listOf()
        }

        if (productionPlan == null && profit && !profitable(bot, craftingRune, essence!!)) {
            bot.log("Runecrafting guide-price margin is no longer positive.")
            stop()
            return emptyList()
        }

        pouches = if (productionPlan != null) emptyList() else EssencePouch.entries.filter { pouch ->
            pouch.level <= bot.runecrafting.staticLevel && pouch.isOwnedBy(bot) &&
                    (bot.attributes()[pouch.essence] == 0 || bot.attributes()[pouch.essenceId] == essence) &&
                    (viaAbyss || pouch.capacity(bot.attributes()[pouch.wear]) > 0)
        }
        val access = buildList {
            if (!tiaraAvailable || productionPlan?.recipe?.tools?.contains(altar.talisman) == true)
                add(Item(altar.talisman))
        }
        val tools = (if (viaAbyss) abyssSupplies() else access) + pouches.map { pouch ->
            Item(pouch.ids.first { bot.itemTracker.contains(it) })
        }
        // The shared inventory initialization obtains this real one-copy talisman through normal acquisition.
        // Finite goals and owned-stock sessions must already own their planned supplies.
        if (isTerminated()) return emptyList()
        // Without a slot beside the tools there is no room for essence, nor to empty a pouch at the altar, and tools
        // that don't fit would make the withdrawal deposit what the trip kept.
        val room = slots - tools.sumOf { it.amount }
        if (room < 1) {
            bot.log("No room in the inventory for this trip's tools and essence.")
            stop()
            return emptyList()
        }
        val amount = minOf(bot.itemTracker.count(essence!!), room, productionPlan?.remainingOperations ?: Int.MAX_VALUE)
        return tools + if (amount > 0) listOf(Item(essence!!, amount)) else emptyList()
    }

    override suspend fun withdrawBankItems(items: List<Item>): Boolean = withTimeoutOrNull(90.seconds) {
        if (!super.withdrawBankItems(items)) return@withTimeoutOrNull false
        if (!viaAbyss && !AltarCrossing.canEnter(bot, altar)) return@withTimeoutOrNull false
        if (productionPlan != null) {
            val loaded = hasEssence()
            if (loaded && !withdrawalRecorded) {
                withdrawalRecorded = true
                BotProductionMetrics.recordRunecrafting(RunecraftingStage.FIRST_LOAD)
            }
            return@withTimeoutOrNull loaded
        }
        val id = essence ?: return@withTimeoutOrNull false
        for (pouch in pouches) {
            if (!isActionSafe(ActionSafety.NON_COMBAT)) return@withTimeoutOrNull false
            val held = bot.attributes()[pouch.essence]
            val wear = bot.attributes()[pouch.wear]
            val capacity = pouch.capacity(wear)
            // Ordinary altar trips cannot repair. Don't fill across a degradation boundary or destroy a worn pouch.
            if (held >= capacity || pouch.capacity(wear + (capacity - held) * 3) < capacity) continue
            if (!refillEssence(id)) return@withTimeoutOrNull false
            if (!bot.inventory.contains(id)) continue
            val pouchId = pouch.ids.firstOrNull { bot.inventory.contains(it) } ?: return@withTimeoutOrNull false
            if (!handler.widgets.clickCloseInterface() || !isActionSafe(ActionSafety.NON_COMBAT) ||
                !handler.inventory.clickItem(1, pouchId) ||
                !waitFor(5.seconds) { bot.attributes()[pouch.essence] > held }) return@withTimeoutOrNull false
        }
        refillEssence(id) && hasEssence() && (!viaAbyss || withinAbyssBudget())
    } == true

    /**
     * Tops up only free inventory slots after native pouch filling; exhausted bank stock permits a final partial trip.
     */
    private suspend fun refillEssence(id: Int): Boolean {
        if (!isActionSafe(ActionSafety.NON_COMBAT)) return false
        val amount = minOf(bot.inventory.computeRemainingSize(), bot.bank.computeAmountForId(id))
        if (amount <= 0) return true
        if (!handler.banking.travelToBankOpen()) return false
        handler.banking.clickBankingMode(false)
        val before = bot.inventory.computeAmountForId(id)
        return handler.banking.withdraw(Item(id, amount)) && bot.inventory.computeAmountForId(id) == before + amount
    }

    override suspend fun onInventoryBankRequested(): Boolean {
        withdrawRunnerOffer()
        val craftingRune = CraftableRune.ALTAR_TO_RUNE[altar] ?: return false
        if (!hasEssence() && compatibleEssence(bot, craftingRune) == null) {
            if (viaAbyss && (inAbyss() || bot.inWilderness() || bot.combat.inCombat()) && !retreat()) {
                stop()
                return false
            }
            if (!prepareEssence()) {
                stop()
                return false
            }
            cachedBank = null
            bankToPrepare("taking the essence just prepared")
            return requestProductionBank(false)
        }
        return requestProductionBank(hasEssence())
    }

    override fun bankParent(zone: SubZone): Zone = if (viaAbyss) Zone.EDGEVILLE else super.bankParent(zone)

    /**
     * Narrows the native altar interaction to the guarded recipe and its outstanding operation count.
     */
    internal fun fundedRuneCraftLimit(rune: CraftableRune): Int? {
        val plan = productionPlan?.takeIf { it.fundedRune } ?: return null
        // The altar listener runs inside the deferred strong action scheduled by its own click.
        if (rune.id != plan.saleGuard?.itemId || bot.scriptStack.current() !== this || isPaused() || isFinished() ||
            isTerminated() || bot.state != EntityState.ACTIVE || !bot.isAlive || bot.isLocked || bot.combat.inCombat()) return 0
        return if (BotProductionPlanner.remainsUseful(bot, plan)) plan.remainingOperations else 0
    }

    override suspend fun onExecuteInZone(): Boolean {
        val zone = activeZone!!
        if (productionPlan != null && !altarRecorded && altar.zone.area.contains(bot.position)) {
            altarRecorded = true
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.ALTAR)
        }
        val craftingRune = rune
        if (craftingRune == null) {
            bot.log("Invalid rune.")
            stop()
            return true
        }
        if(essence == null) {
            bot.log("Invalid essence.")
            stop()
            return true
        }

        if (!bot.inventory.contains(essence!!)) {
            val pouch = pouches.firstOrNull { bot.attributes()[it.essence] > 0 &&
                    bot.attributes()[it.essenceId] == essence && it.ids.any { id -> bot.inventory.contains(id) } }
            if (pouch == null) {
                bankToPrepare("out of essence")
                return true
            }
            val pouchId = pouch.ids.first { bot.inventory.contains(it) }
            // Pouch emptying consumes no input id, so use stored essence as its progress check.
            val held = bot.attributes()[pouch.essence]
            if (!handler.widgets.clickCloseInterface() || !handler.inventory.clickItem(2, pouchId) ||
                !waitFor(5.seconds) { bot.attributes()[pouch.essence] < held }) stop()
            return true
        }

        if (altarObject == null) {
            altarObject = world.locator
                .findObjects(zone.area.centerPosition, zone.area.tileRadius) { it.id == craftingRune.insideAltarObject }
                .firstOrNull()
        }

        bot.log("Attempting to interact with Runecrafting altar.")
        val altarObj = altarObject
        if (altarObj == null) {
            bot.log("No Runecrafting altar object found in zone area.")
            productionPlan?.let { tryAlternative(it, altarUnavailable = true) }
            stop()
            return true
        }

        val input = essence!!
        val before = bot.inventory.computeAmountForId(input)
        val plan = productionPlan
        val offer = if (!viaAbyss && plan?.saleGuard == null && plan?.hasNextStage() != true &&
            (plan?.remainingOperations ?: 0) <= before) Route(altar, input) else null
        if (offer != null) {
            runnerOffer = offer
            RuneRunningCoordinator.advertise(this, offer, training = !profit)
        }
        if (fundedRuneCraftLimit(craftingRune) == 0) {
            stop()
            return true
        }
        attemptProduction(input, dexterityDelay = false) {
            handler.interactions.interactLocally(1, altarObj) {
                isActionSafe() && fundedRuneCraftLimit(craftingRune) != 0
            }
        }
        if (plan != null && !craftRecorded && bot.inventory.computeAmountForId(input) < before) {
            craftRecorded = true
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.CRAFTED)
        }
        if (offer != null && !hasEssence() && bot.inventory.computeAmountForId(input) < before) {
            settlePlannedProduction()
            if ((plan?.remainingOperations ?: 0) == 0 && isActionSafe()) {
                RuneRunningCoordinator.activeCrafterScript(this, offer)?.let { host ->
                    bot.scriptStack.pushHead(host)
                    return true
                }
            }
            withdrawRunnerOffer()
        }

        bot.naturalDecisionDelay()
        return true
    }

    override fun snapshot(): BotScriptData {
        val data = CraftRuneData()
        saveInventoryState(data)
        data.altar = altar
        data.viaAbyss = viaAbyss
        data.profit = profit
        data.renewed = renewed
        data.usedAlternative = usedAlternative
        return data
    }

    override fun onPaused() {
        withdrawRunnerOffer()
        altarObject = null
        if (ownsDialogue) {
            bot.overlays.closeWindows()
            ownsDialogue = false
        }
    }

    private fun withdrawRunnerOffer() {
        runnerOffer?.let { RuneRunningCoordinator.withdrawOffer(this, it) }
        runnerOffer = null
    }

    /**
     * Packs four owned healing foods and optional owned passage tools. Law trips leave prohibited tools banked.
     * No armour is required, so tool-free eyes and gaps remain available for every altar.
     */
    private fun abyssSupplies(): List<Item> {
        val food = Food.values().filter { it.heal >= 8 && bot.itemTracker.count(it.id) >= 4 }
            .maxByOrNull { it.heal }
        if (food == null || bot.health < 30) {
            stop()
            return emptyList()
        }
        val tools = listOfNotNull(
            Pickaxe.values().filter { it.level <= bot.mining.level && bot.itemTracker.contains(it.id) }
                .maxByOrNull { it.level }?.id,
            Axe.values().filter { it.level <= bot.woodcutting.level && bot.itemTracker.contains(it.id) }
                .maxByOrNull { it.level }?.id,
            ObstacleAttempt.TINDERBOX.takeIf { bot.itemTracker.contains(it) }
        ).distinct().map { Item(it) }.filter { altar != Altar.LAW || !forbiddenOnLawRift(it) }
        return listOf(Item(food.id, 4)) + tools
    }

    /**
     * Uses the law rift's native Entrana search policy, including its hand-armour exception.
     */
    private fun forbiddenOnLawRift(item: Item): Boolean =
        Entrana.isForbidden(item) && item.equipDef?.index != Equipment.HANDS

    /**
     * Budgets the entire carried loss before entry, since the mage applies a skull and drains protection prayer.
     * Skillers can Runecraft without acquiring a PK profile; their personality still bounds the same 5–25% risk.
     */
    private fun withinAbyssBudget(): Boolean {
        val share = PkRiskBudget.basisPoints(bot.personality.confidence, bot.personality.intelligence,
            bot.preferences.activities[io.luna.game.model.mob.bot.brain.BotActivity.PKING] ?: 0.0)
        return PkRiskBudget.assessor(bot, PlayerDeathItems.losesItems(bot, Luna.settings().game().betaMode()),
            shareOverride = share, keepCountOverride = 0)(
            bot.inventory.filterNotNull(), bot.equipment.filterNotNull(), false).withinBudget
    }

    /**
     * Uses exact supplied containment rather than cached subzones, which update on the movement tick.
     */
    private fun inAbyss(): Boolean = bot.position.z == 0 && SubZone.ABYSS.area.contains(bot.position)

    /**
     * Rechecked while approaching native interactions and waiting for their effects. NPC aggression does not turn
     * a Runecrafting trip into combat training; player attacks, low health or excess loss abort the trip.
     */
    private fun journeySafe(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive && bot.healthPercent >= 45 &&
        !(bot.combat.inCombat() && handler.combat.opponent() is Player)

    /**
     * Authorizes global Abyss entry only after this activity has prepared its carried pack and combat guards.
     */
    internal fun permitsAbyssEntry(): Boolean = viaAbyss && guardsInstalled && hasEssence() &&
        bot.recentEscape?.avoids(SubZone.ABYSS_ENTRY_MAGE) != true && journeySafe() && withinAbyssBudget()

    override suspend fun beforeZoneWork(): Boolean {
        if (!viaAbyss) return false
        if (bot.healthPercent < 70) handler.inventory.eatAnyFood(minimumHeal = 8)
        if (journeySafe() && withinAbyssBudget()) return false
        retreat()
        stop()
        return true
    }

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean {
        if (!viaAbyss) {
            val arrived = super.travelToWorkZone(zone, bank)
            if (!arrived) productionPlan?.let { tryAlternative(it, altarUnavailable = true) }
            return arrived
        }
        if (zone.area.contains(bot.position)) return true
        if (!inAbyss() && bot.recentEscape?.avoids(SubZone.ABYSS_ENTRY_MAGE) == true) return false
        val arrived = withTimeoutOrNull(180.seconds) {
            if (!journeySafe() || !withinAbyssBudget()) return@withTimeoutOrNull false
            // Always approach the mage through the configured travel system; never teleport directly into the Abyss.
            if (!inAbyss()) {
                // The prepared pack fills the inventory. Prevent travel from banking it to make room for jewellery.
                if (!handler.webWalkTo(zone = SubZone.ABYSS_ENTRY_MAGE, bank = BankAccess.NONE) || !journeySafe() ||
                    !hasEssence() || !withinAbyssBudget()) return@withTimeoutOrNull false
                val mage = world.locator.findNpcs(SubZone.ABYSS_ENTRY_MAGE.inside, 12) { it.id == 2257 }.firstOrNull()
                if (!handler.interactions.interact(AbyssCrossing.MAGE_OPTION, mage) { journeySafe() } ||
                    !waitFor(10.seconds) { (inAbyss() && !bot.isLocked) || !journeySafe() } ||
                    !inAbyss() || bot.isLocked) return@withTimeoutOrNull false
            }
            if (!crossPassage() || !repairPouches() || !journeySafe() || !withinAbyssBudget()) return@withTimeoutOrNull false
            if (altar == Altar.LAW && (bot.inventory.filterNotNull() + bot.equipment.filterNotNull())
                    .any { forbiddenOnLawRift(it) }) return@withTimeoutOrNull false
            val rift = AbyssRift.valueOf(altar.name)
            val obj = world.locator.findObjects(SubZone.ABYSS.inside, 64) { it.id == rift.id }.firstOrNull()
            handler.interactions.interact(1, obj) { journeySafe() } && waitFor(5.seconds) {
                zone.area.contains(bot.position) || !journeySafe()
            } && zone.area.contains(bot.position)
        } == true
        if (!arrived) {
            if (retreat()) productionPlan?.let { tryAlternative(it, altarUnavailable = true) }
            stop()
        }
        return arrived
    }

    /**
     * Chooses a usable native morph, favouring open passages and stronger obstacle skills, then proximity.
     * Each unsuccessful attempt consumes the shared script's configured retry allowance.
     */
    private suspend fun crossPassage(): Boolean {
        repeat(maxFailures) {
            if (!journeySafe()) return false
            val options = world.locator.findObjects(SubZone.ABYSS.inside, 64) { obj ->
                AbyssPassage.entries.any { it.id == obj.id }
            }.mapNotNull { obj ->
                val score = when (ObstacleAttempt.obstacleFor(bot, obj)) {
                    AbyssObstacle.PASSAGE -> 1000
                    AbyssObstacle.ROCK -> if (Pickaxe.computePickType(bot) != null) bot.mining.level else -1
                    AbyssObstacle.TENDRILS -> if (Axe.computeAxeType(bot) != null) bot.woodcutting.level else -1
                    AbyssObstacle.BOIL -> if (bot.inventory.contains(ObstacleAttempt.TINDERBOX)) bot.firemaking.level else -1
                    AbyssObstacle.EYES -> bot.thieving.level
                    AbyssObstacle.GAP -> bot.agility.level
                    else -> -1
                }
                if (score < 0) null else obj to score
            }.sortedWith(compareByDescending<Pair<GameObject, Int>> { it.second }
                .thenBy { bot.position.computeLongestDistance(it.first.position) })
            val obj = options.firstOrNull()?.first ?: return false
            val passage = AbyssPassage.entries.first { it.id == obj.id }
            if (handler.interactions.interact(1, obj) { journeySafe() } && waitFor(20.seconds) {
                    (!bot.isLocked && bot.position.isWithinDistance(passage.inner, 1)) || !journeySafe()
                } && !bot.isLocked && bot.position.isWithinDistance(passage.inner, 1)) return true
        }
        return false
    }

    /**
     * Requests repairs through the Dark Mage's ordinary dialogue. Repairing even light wear here prevents the next
     * bank fill from destroying a pouch; native dialogue owns all item-id and attribute changes.
     */
    private suspend fun repairPouches(): Boolean {
        if (!EssencePouch.needsRepair(bot)) return true
        val mage = world.locator.findNpcs(SubZone.ABYSS.inside, 64) { it.id == 2262 }.firstOrNull() ?: return false
        ownsDialogue = true
        try {
            if (!handler.interactions.interact(1, mage) { journeySafe() }) return false
            return withTimeoutOrNull(60.seconds) {
                while (journeySafe() && EssencePouch.needsRepair(bot)) {
                    val options = bot.overlays[OptionDialogue::class]
                    if (options != null) {
                        val response = listOf("I need your help with something...", "Can you repair my pouches?")
                            .firstOrNull { it in options.options } ?: return@withTimeoutOrNull false
                        if (!handler.widgets.clickDialogueOption(response)) return@withTimeoutOrNull false
                    }
                    delay(1.seconds)
                }
                journeySafe() && !EssencePouch.needsRepair(bot)
            } == true
        } finally {
            bot.overlays.closeWindows()
            ownsDialogue = false
        }
    }

    /**
     * Uses native travel and Wilderness escape routes, never direct player movement.
     */
    private suspend fun retreat(): Boolean = withTimeoutOrNull(30.seconds) {
        if (!awaitActionSafety(ActionSafety.COMBAT)) return@withTimeoutOrNull false
        if (bot.inWilderness()) return@withTimeoutOrNull handler.combat.fleeWilderness()
        if (inAbyss() || bot.combat.inCombat()) {
            handler.webWalkTo(SubZone.HOME, bank = BankAccess.NONE, fallback = false)
            return@withTimeoutOrNull waitFor(10.seconds) {
                !inAbyss() && !bot.inWilderness() && !bot.combat.inCombat()
            }
        }
        true
    } == true

    override suspend fun finish() {
        withdrawRunnerOffer()
        if (isPaused()) return
        try {
            recordPurchase()
            if (viaAbyss && bot.state == EntityState.ACTIVE && bot.isAlive) {
                withContext(NonCancellable) { retreat() }
            }
        } finally {
            if (guardsInstalled) {
                bot.combat.isDisabled = previousCombatDisabled
                guardsInstalled = false
            }
        }
    }
}
