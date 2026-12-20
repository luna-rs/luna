package api.bot.script

import api.bot.bank.BankFetch
import api.bot.inventory.ProductionContinuation
import api.bot.bank.Supplies
import api.bot.bank.TripKit
import api.bot.bank.Supply
import api.bot.action.SUPPLY_TRIP_TIMEOUT
import api.bot.action.trading.NativeOutputDemand
import game.bot.scripts.trading.NativeProductionSaleScript

import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplySources
import api.bot.action.sourcesForStock
import api.bot.action.stockForms
import api.bot.action.stockIdFor
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTrainingSupplies
import api.bot.action.trading.BotReusableItems
import api.bot.Suspendable.naturalDexterityDelay
import api.bot.Suspendable.waitFor
import api.bot.script.ZonedBotScript.Companion.ZonedBotScriptData
import api.bot.zone.SubZone
import api.predef.itemDef
import api.predef.SKILL_RUNECRAFTING
import api.bot.social.SocialBotScript
import api.predef.ext.*
import com.google.gson.JsonObject
import com.google.gson.JsonArray
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.bot.coordinator.skill.BotProductionPlanner
import engine.bot.coordinator.skill.SkillingCoordinator.Companion.profitMode
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.Reason
import engine.bot.economy.BotProductionMetrics.Source
import engine.bot.speech.BotConversationPool.ConversationSpeech
import io.luna.game.action.ActionType
import io.luna.game.action.impl.ItemContainerAction.InventoryAction
import io.luna.game.model.item.Item
import io.luna.game.model.item.GroundItem
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

/**
 * A base script for inventory-driven activities that operate inside one or more zones.
 *
 * This script handles the common loop for activities that need to withdraw a fixed set of items from the bank, perform
 * an action until banking is needed again, and avoid re-executing while the bot is already busy with a weak action.
 *
 * Production subclasses reuse [productionWithdraw], [requestProductionBank], and [attemptProduction], supplying
 * recipe requirements and the normal player interaction. Failure budgets and their legacy JSON fields live here.
 * [verifiedProductionWithdrawals] opts production scripts into bounded unnoted withdrawal verification; existing
 * inventory scripts retain their default withdrawal behavior. Custom stock targets, output space, prerequisites,
 * and completion remain in the activity script. Production startup acquires useful carried batches through the shared
 * quantity-aware shop acquisition before an optional activity-specific prerequisite is queued.
 *
 * Subclasses provide the required withdrawal items, the activity-specific execution step, and the condition that decides
 * when another banking trip is needed.
 *
 * @param bot The bot running this script.
 * @param duration How long this script should run before completing normally.
 * @param zones The candidate zones this script may operate in.
 * @author lare96
 */
abstract class InventoryBotScript(
    bot: Bot,
    duration: Duration,
    zones: MutableList<SubZone>
) : ZonedBotScript(bot, duration, zones), SocialBotScript {

    /**
     * Only native batch activities with natural waiting periods opt into ambient conversation.
     */
    protected open val ambientProductionTopic: ConversationSpeech? = null

    override fun ambientConversationTopic(): ConversationSpeech? = ambientProductionTopic

    override fun canSocialize(): Boolean = canTalkWhileWorking()

    override fun canTalkWhileWorking(): Boolean = canContinueConversation() &&
        bot.actions.first(InventoryAction::class.java) != null

    override fun canContinueConversation(): Boolean = ambientProductionTopic != null && !forceBanking &&
        duration > Duration.ZERO && activeZone?.area?.contains(bot.position) == true &&
        bot.walking.isEmpty && !bot.navigator.isActive && !bot.combat.inCombat() && bot.combat.target == null &&
        !bot.overlays.hasWindow()

    /**
     * Optional experience-bearing skill checked before startup and each production cycle.
     */
    protected open val trainingSkill: Int? = null

    /**
     * Stops resumed or active production when its skill no longer fits the account build.
     */
    private fun trainingAllowed(): Boolean {
        if (trainingSkill?.let { BotCombatActionHandler.mayGainExperience(bot, it) } != false) return true
        recordProductionOutcome(Reason.ACCOUNT_RESTRICTION)
        stop()
        return false
    }

    companion object {
        /**
         * Common production retry state stored with the existing duration and zones.
         * Flat failures/bankFailures fields remain compatible with previously saved recipe data classes.
         * Recipe subclasses add their own identifiers and call super from load/save.
         *
         * @author lare96
         */
        open class InventoryScriptData : ZonedBotScriptData() {
            /** Consecutive production interactions without verified production progress. */
            var failures = 0
            /** Unresolved banking requests since the last verified withdrawal. */
            var bankFailures = 0
            /**
             * The actual tried site whose third failure has not yet completed its zone transition.
             * Absence preserves the legacy meaning of an exhausted failure counter.
             */
            var failedZone: SubZone? = null
            /**
             * Sites already exhausted by this session, retained when its original zones are saved.
             */
            var failedZones: Set<SubZone> = emptySet()
            /**
             * Optional finite production guard; legacy sessions retain their existing lifecycle.
             */
            var productionPlan: ProductionPlan? = null
            var productionBatch: Map<Int, Int> = emptyMap()
            var startupSupplyDeadline = 0L
            override fun load(data: JsonObject) {
                super.load(data)
                failures = data.get("failures")?.asInt ?: 0
                bankFailures = data.get("bankFailures")?.asInt ?: 0
                failedZone = data.get("failed_zone")?.takeUnless { it.isJsonNull }?.asString?.let(SubZone::fromSavedName)
                failedZones = data.getAsJsonArray("failed_zones")?.mapNotNull { SubZone.fromSavedName(it.asString) }?.toSet()
                    ?: emptySet()
                productionPlan = data.getAsJsonObject("production_plan")?.let(ProductionPlan::load)
                startupSupplyDeadline = data.get("startup_supply_deadline")?.asLong ?: 0L
                productionBatch = data.getAsJsonObject("production_batch")?.also { require(it.size() <= 16) }
                    ?.entrySet()?.associate { it.key.toInt() to it.value.asInt } ?: emptyMap()
                require(productionBatch.all { (id, amount) -> id >= 0 && amount >= 0 &&
                    productionPlan?.let { id in it.recipe.materials || id in it.recipe.products } == true })
            }
            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("failures", failures)
                data.addProperty("bankFailures", bankFailures)
                if (failedZone == null) data.remove("failed_zone") else data.addProperty("failed_zone", failedZone!!.name)
                if (failedZones.isEmpty()) data.remove("failed_zones") else
                    data.add("failed_zones", JsonArray().also { array -> failedZones.forEach { array.add(it.name) } })
                if (productionPlan == null) data.remove("production_plan") else
                    data.add("production_plan", productionPlan!!.save())
                if (startupSupplyDeadline > 0L) data.addProperty("startup_supply_deadline", startupSupplyDeadline)
                if (productionBatch.isEmpty()) data.remove("production_batch") else
                    data.add("production_batch", JsonObject().also { batch ->
                        productionBatch.forEach { (id, amount) -> batch.addProperty(id.toString(), amount) }
                    })
            }
        }
    }

    /** Consecutive failed attempts allowed; banking and interactions have independent budgets. */
    protected open val maxFailures = 3
    /** Enables the common fifteen-second, unnoted, inventory-verified production withdrawal. */
    protected open val verifiedProductionWithdrawals = false
    /**
     * Runs an owned-stock disposal batch without creating replacement demand or purchasing missing inputs.
     */
    protected open val ownedSuppliesOnly = false
    /**
     * The selected finite goal, retained through native recipe snapshots and temporary child purchases.
     */
    var productionPlan: ProductionPlan? = null
        private set

    override val allowsPaidTravel: Boolean get() = productionPlan?.allowAcquisition != false
    private var plannedBatch: Map<Int, Int> = emptyMap()
    private var productionHandedOff = false
    private var productionOutcomeRecorded = false

    /**
     * Records one terminal boundary for this finite owner, without retaining a history or querying market state.
     */
    private fun recordProductionOutcome(reason: Reason) {
        if (reason == Reason.MATERIALS_UNAVAILABLE || reason == Reason.ACQUISITION_EXHAUSTED) {
            (productionPlan?.goalSkill ?: trainingGoal ?: trainingSkill)?.let { bot.memory.diary.supplyFailure(it) }
        }
        val plan = productionPlan ?: return
        if (productionOutcomeRecorded) return
        productionOutcomeRecorded = true
        BotProductionMetrics.recordDecision(bot, Source.PRODUCTION, reason, plan = plan)
    }

    private fun exhaustedProductionReason(): Reason =
        if (bankFailures >= maxFailures) Reason.BANK_EXHAUSTED else Reason.ACTION_EXHAUSTED

    private fun plannedEndReason(plan: ProductionPlan): Reason = when {
        plan.remainingOperations == 0 -> Reason.COMPLETED
        plan.deadline <= System.currentTimeMillis() -> Reason.EXPIRED
        !hasPlannedLevel(plan) -> Reason.LEVEL
        !BotCombatActionHandler.mayGainExperience(bot, plan.recipe.skill) -> Reason.ACCOUNT_RESTRICTION
        plan.training && !BotCombatActionHandler.wantsToTrain(bot, plan.goalSkill) -> Reason.NO_EXPERIENCE
        else -> Reason.CANCELLED
    }

    private fun hasPlannedLevel(plan: ProductionPlan): Boolean {
        val skill = bot.skill(plan.recipe.skill)
        return skill.staticLevel >= plan.recipe.level && skill.level >= plan.recipe.level
    }

    override fun allowsLoot(item: GroundItem): Boolean = productionPlan == null && super.allowsLoot(item)

    override fun savedSupplyPlan(): ProductionPlan? = productionPlan

    /**
     * Attaches the goal before startup so shared banking cannot enter unbudgeted acquisition.
     */
    fun planProduction(plan: ProductionPlan): InventoryBotScript {
        check(productionPlan == null)
        productionPlan = plan
        trainingGoal = plan.goalSkill.takeIf { plan.training }
        return this
    }

    private var productionTools = emptySet<Int>()
    /** Consecutive interactions without verified production progress. */
    protected var failures = 0
        private set
    /** Unresolved production banking requests; reset only after a successful withdrawal. */
    protected var bankFailures = 0
        private set
    /**
     * Whether the banking request under way is already charged to [bankFailures]. The bank trip asks again on each pass
     * until the bot reaches its bank, and a walk cut short on the way, by a pause or a fight, is the same request.
     */
    private var bankRequestCharged = false
    /**
     * Exact failed-site identity survives cancellation between the final attempt and zone departure.
     */
    private var failedProductionZone: SubZone? = null
    /**
     * Prevents a later snapshot of original destinations from reintroducing previously exhausted sites.
     */
    private val failedProductionZones = linkedSetOf<SubZone>()

    /**
     * Starts a fresh interaction budget after an activity abandons a work site. Banking failures are retained.
     */
    protected fun resetProductionFailures() {
        failures = 0
        failedProductionZone = null
    }

    /** Restores retry state; duration and zones are supplied to the script constructor. */
    protected fun restoreInventoryState(data: InventoryScriptData) {
        failures = data.failures
        bankFailures = data.bankFailures
        failedProductionZone = data.failedZone
        failedProductionZones.addAll(data.failedZones)
        data.failedZone?.let { failedProductionZones.add(it) }
        data.productionPlan?.let(::planProduction)
        plannedBatch = data.productionBatch
        startupSupplyDeadline = data.startupSupplyDeadline
    }

    /** Writes common configuration and counters into a recipe snapshot using the legacy field names. */
    protected fun saveInventoryState(data: InventoryScriptData) {
        data.duration = duration
        data.zones = originalZones.toMutableList()
        data.failures = failures
        data.bankFailures = bankFailures
        data.failedZone = failedProductionZone
        data.failedZones = failedProductionZones.toSet()
        data.productionPlan = productionPlan
        data.productionBatch = plannedBatch
        data.startupSupplyDeadline = startupSupplyDeadline
    }

    /**
     * Banking and legacy interaction exhaustion always end the session. A recorded newly failed site
     * may instead complete its exact pending zone transition without retrying an unrelated location.
     */
    protected fun productionRetriesExhausted(): Boolean =
        bankFailures >= maxFailures || failures >= maxFailures && failedProductionZone == null

    /** The selected recipe's startup requirements; rebuilt rather than persisted on each resume. */
    private class StartupSupplies(
        val items: List<Item>, val tools: Set<Int>, val allowAcquisition: Boolean, val prepareMissing: () -> Boolean
    )
    private var startupSupplies: StartupSupplies? = null
    private var startupSupplyDeadline = 0L

    /**
     * Plans minimum inputs and tools without ending a session solely because supplies are missing.
     * Suspending acquisition belongs to onInit. Unbuyable nest/lamp inputs retain requestMissing=false;
     * levels, safety and exhausted retry budgets still reject before any acquisition.
     */
    protected fun productionWithdraw(
        materials: List<Item>, tools: Set<Int> = emptySet(), levelEligible: Boolean = true,
        requestMissing: Boolean = true, prepareMissing: () -> Boolean = { false }
    ): List<Item> {
        if (productionRetriesExhausted() || !isActionSafe() || !levelEligible) {
            recordProductionOutcome(if (productionRetriesExhausted()) exhaustedProductionReason()
                else if (!levelEligible) Reason.LEVEL else Reason.CANCELLED)
            stop()
            return emptyList()
        }
        val items = tools.map { Item(it) } + materials
        productionTools = tools
        if (requestMissing && !ownedSuppliesOnly && productionPlan == null && !bot.profitMode)
            BotTrainingSupplies.remember(bot, trainingGoal ?: trainingSkill, materials, tools, carriedBatch = true)
        if (!ownedSuppliesOnly && productionPlan == null)
            BotTradeIntentions.recordSupplies(bot, materials, tools, stockTarget = 1_000)
        if (!bot.ownsProductionSupplies(materials, tools)) {
            if (!requestMissing) { recordProductionOutcome(Reason.MATERIALS_UNAVAILABLE); stop(); return emptyList() }
            if (!ownedSuppliesOnly && productionPlan == null) items.filter { bot.bank.computeAmountForId(it.id).toLong() +
                    bot.inventory.computeAmountForId(it.id) < it.amount }.forEach {
                val target = if (it.id in tools) {
                    if (BotReusableItems.isReusable(it.id)) 1 else 3
                } else maxOf(1_000, it.amount)
                BotTradeIntentions.recordStockTarget(bot, it.id, target)
            }
        }
        startupSupplies = StartupSupplies(items, tools.toSet(), requestMissing && !ownedSuppliesOnly, prepareMissing)
        bankToPrepare("taking the startup supplies")
        return items
    }

    /**
     * Plans balanced recipe quantities using real stackability and one reserved currency slot. Tools stay at one
     * copy; stock targets, carried capacity, accessible shop stock and actual currency balances limit each batch.
     * Native purchases recheck the quotes after travel. Legacy withdrawal lists retain their exact quantities.
     */
    private fun startupPurchaseTargets(startup: StartupSupplies): Map<Int, Int> {
        val materials = startup.items.filterNot { it.id in startup.tools }
        val stackedSlots = materials.count { it.itemDef.isStackable }
        val looseSlots = materials.filterNot { it.itemDef.isStackable }.sumOf { it.amount.toLong() }
        val availableSlots = (bot.inventory.capacity() - 1 - startup.tools.size - stackedSlots).coerceAtLeast(0)
        val capacity = if (looseSlots == 0L) 1_000 else (availableSlots / looseSlots).coerceAtMost(1_000).toInt()
        val stockLimit = materials.minOfOrNull { item ->
            val target = bot.preferences.getWantedItem(item.id)?.target()?.coerceAtLeast(item.amount) ?: 1_000
            (target / item.amount).coerceAtLeast(1)
        } ?: 1
        fun owned(id: Int) = stockForms(id).sumOf { stockId ->
            bot.bank.computeNonDynamicAmountForId(stockId).toLong() + bot.inventory.computeNonDynamicAmountForId(stockId)
        }
        fun affordable(operations: Int): Boolean {
            val costs = HashMap<Int, Long>()
            for (item in materials) {
                var missing = (item.amount.toLong() * operations - owned(item.id)).coerceAtLeast(0)
                if (missing == 0L) continue
                val shops = bot.world.shops.sourcesForStock(item.id).asSequence().filter { it.npcSellers.isNotEmpty() }
                    .map { shop -> shop to shop.stockIdFor(item.id) }
                    .filter { (shop, stockId) -> shop.items.computeAmountForId(stockId) > 0 }
                    .sortedWith(compareBy({ it.first.currency.id != 995 },
                        { (shop, stockId) -> shop.computeBuyValue(stockId, 1).orElse(Int.MAX_VALUE) }))
                for ((shop, stockId) in shops) {
                    val amount = minOf(missing, shop.items.computeAmountForId(stockId).toLong()).toInt()
                    val quote = shop.computeBuyValue(stockId, amount).orElse(-1)
                    if (quote < 0) continue
                    val currency = shop.currency.id
                    val cost = (costs[currency] ?: 0L) + quote
                    if (cost > owned(currency)) return false
                    costs[currency] = cost
                    missing -= amount
                    if (missing == 0L) break
                }
                if (missing > 0) return false
            }
            return true
        }
        var operations = 1
        var limit = minOf(capacity, stockLimit).coerceAtLeast(1)
        while (operations < limit) {
            val candidate = operations + (limit - operations + 1) / 2
            if (affordable(candidate)) operations = candidate else limit = candidate - 1
        }
        return startup.items.associate { item -> item.id to
            if (item.id in startup.tools) 1 else (item.amount.toLong() * operations).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
    }

    /**
     * Secures every recipe minimum before optional batch purchases, preserving all basket items during banking.
     * A single deadline covers both phases. Limited funds, shop stock or a top-up timeout never discard a usable
     * partial batch; an absent recipe minimum still allows the activity's existing preparation callback.
     */
    private suspend fun obtainStartupSupplies(items: List<Item>, targets: (() -> Map<Int, Int>)? = null): Boolean {
        val minimums = items.associate { it.id to it.amount }
        fun stocked(required: Map<Int, Int>) = required.all { (id, amount) ->
            bot.bank.computeAmountForId(id).toLong() + bot.inventory.computeAmountForId(id) >= amount
        }
        if (startupSupplyDeadline == 0L) startupSupplyDeadline = System.currentTimeMillis() + SUPPLY_TRIP_TIMEOUT.inWholeMilliseconds
        if (!stocked(minimums) && awaitActionSafety()) {
            handler.shop.obtainWantedItems(minimums, startupSupplyDeadline)
        }
        val purchases = if (stocked(minimums)) targets?.invoke() else null
        if (!isPaused() && purchases != null && !stocked(purchases) && awaitActionSafety()) {
            val remaining = startupSupplyDeadline - System.currentTimeMillis()
            if (remaining > 0L) withTimeoutOrNull(remaining) { handler.shop.obtainWantedItems(purchases) }
        }
        if (stocked(minimums) && !isPaused()) startupSupplyDeadline = 0L
        return stocked(minimums)
    }

    /**
     * Allows banking only when safe and necessary, charging its independent retry budget once a request: the passes that
     * ask again until the bot reaches its bank ([onBankOpen]) are free.
     * canContinue includes supplies and recipe-specific output space. Initial requests retain the
     * existing lifecycle behavior and do not charge this budget.
     */
    protected fun requestProductionBank(canContinue: Boolean): Boolean {
        if (!isActionSafe()) return false
        if (!forceBanking && canContinue) {
            bankRequestCharged = false
            return false
        }
        if (bankRequestCharged) return true
        if (bankFailures >= maxFailures) { recordProductionOutcome(Reason.BANK_EXHAUSTED); stop(); return false }
        bankFailures++
        bankRequestCharged = true
        return true
    }

    /**
     * Checks safety, current recipe level, and carried supplies/output space before a production attempt.
     * Temporary unsafe states defer work; level loss ends the session; missing capacity or inputs force banking.
     */
    protected fun productionReady(canContinue: Boolean, levelEligible: Boolean = true): Boolean {
        if (!isActionSafe()) return false
        if (!levelEligible) { recordProductionOutcome(Reason.LEVEL); stop(); return false }
        if (!canContinue) { bankFor(); return false }
        return true
    }

    /**
     * Whether every bank trip restocks the same materials and tools, so that the batch ([withdraw]) can stand for the
     * script's [tripKit]. Scripts whose [bankWithdraw] may switch to another material leave it `false`, and bank as
     * before.
     */
    protected open val restocksSameMaterials = false

    /**
     * The batch, each item needed at least once. The script withdraws it itself ([onBankOpen]), so the kit only decides
     * whether a trip is worth making, and keeps the tools from counting as something to put away.
     */
    override fun tripKit(): TripKit? = if (!restocksSameMaterials) null else
        TripKit(withdraw.map { Supplies.asked(it.id, fill = it.amount) }, coversRestock = true)

    /**
     * The bank holds none of a material that ran out, and there is nothing to put away. At the bank this session would
     * stop for the same reason ([onBankOpen]), so it stops here instead. A supply that isn't part of the batch, such as
     * the jungle cure, is left to the parent.
     */
    override suspend fun onBankCantHelp(supply: Supply) {
        if (supply !in tripKit()?.supplies.orEmpty()) return super.onBankCantHelp(supply)
        bot.log("The bank has no ${supply.what} for another batch. Stopping script.")
        recordProductionOutcome(Reason.MATERIALS_UNAVAILABLE)
        stop()
    }

    /**
     * Runs a player interaction with a fifteen-second start bound and ten-second progress wait.
     * Closing interfaces, progress detection, retries, and optional dexterity pacing are shared.
     * Unavailable targets fail without closing an interface or starting an interaction.
     * Optional output tracking also accepts newly produced items, including spells with beta-mode cost bypasses.
     * State-only activities can supply [progressCondition], such as clearing a dead farming patch with a reusable tool.
     * [neutralCompletion] can settle a confirmed contested interaction without changing its production failure budget.
     * The callback starts normal gameplay; it must not directly create products or award experience.
     */
    protected suspend fun attemptProduction(
        inputId: Int, dexterityDelay: Boolean = true, available: Boolean = true, outputId: Int? = null,
        progressCondition: () -> Boolean = { false },
        neutralCompletion: () -> Boolean = { false },
        start: suspend (amount: Int) -> Boolean
    ) {
        if (!isActionSafe()) return
        val attemptedZone = activeZone
        val before = bot.inventory.computeAmountForId(inputId)
        val outputBefore = outputId?.let { bot.inventory.computeAmountForId(it) } ?: 0
        val started = available && withTimeoutOrNull(15_000) {
            handler.widgets.clickCloseInterface() && isActionSafe() && start(before)
        } == true
        var progressed = false
        var neutral = false
        if (started) waitFor(10.seconds) {
            progressed = bot.inventory.computeAmountForId(inputId) < before ||
                (outputId != null && bot.inventory.computeAmountForId(outputId) > outputBefore) || progressCondition()
            neutral = !progressed && neutralCompletion()
            progressed || neutral
        }
        if (progressed) failures = 0 else if (!neutral && isActionSafe() && ++failures >= maxFailures) {
            val zone = attemptedZone
            if (zones.size <= 1 || zone == null) {
                recordProductionOutcome(Reason.ACTION_EXHAUSTED)
                stop()
            } else {
                failedProductionZone = zone
                failedProductionZones.add(zone)
            }
        }
        if (dexterityDelay) bot.naturalDexterityDelay()
    }

    /**
     * The items this script needs to withdraw from the bank.
     *
     * This is initialized from [withdraw]. Scripts with variable batch sizes can refresh it through [bankWithdraw]
     * after each deposit.
     */
    protected var withdraw: List<Item> = emptyList()
        private set

    /**
     * Optional preparation before supply planning, including returning a resumed hazardous trip to safety.
     * The shared initialization and quantity checks still run after this hook succeeds.
     */
    protected open suspend fun beforeInventoryInit(): Boolean = true

    protected open val preferNearbyWorkZone: Boolean get() = productionPlan?.fixedTrainingBatch == true

    override fun selectWorkZone(): SubZone? {
        // Zoned travel recovery can rebuild original candidates; exhausted work sites stay retired.
        zones.removeAll(failedProductionZones)
        if (preferNearbyWorkZone)
            return zones.minByOrNull { it.inside.computeLongestDistance(bot.position) }
        return super.selectWorkZone()
    }

    final override suspend fun onInit(resumed: Boolean): Boolean {
        settlePlannedProduction()
        if (!inventorySupplyInitAllowed(resumed)) { recordProductionOutcome(Reason.CANCELLED); stop(); return false }
        // A paused attempt belongs to its recorded site, not whichever candidate is selected on resume.
        zones.removeAll(failedProductionZones)
        if (failedProductionZone != null) resetProductionFailures()
        if (zones.isEmpty()) { recordProductionOutcome(Reason.NO_SOURCE); stop(); return false }
        if (!trainingAllowed()) return false
        if (productionRetriesExhausted()) {
            recordProductionOutcome(exhaustedProductionReason())
            stop()
            return false
        }
        val planned = productionPlan
        if (planned != null && !preparePlannedSupplies(planned)) return false
        if (!beforeInventoryInit()) return false
        startupSupplies = null
        withdraw = withdraw()
        if (isTerminated() || isPaused()) return false
        if (planned != null && withdraw.none { it.id == planned.recipe.materials.keys.first() }) {
            stopPlannedProduction()
            return false
        }
        val startup = startupSupplies
        val supplied = if (ownedSuppliesOnly || startup?.allowAcquisition == false) {
            (startup?.items ?: withdraw).all { bot.bank.computeAmountForId(it.id).toLong() +
                    bot.inventory.computeAmountForId(it.id) >= it.amount }
        } else if (planned != null) (startup?.items ?: withdraw).all {
            bot.bank.computeAmountForId(it.id).toLong() + bot.inventory.computeAmountForId(it.id) >= it.amount
        } else obtainStartupSupplies(startup?.items ?: withdraw,
            startup?.let { plan -> { startupPurchaseTargets(plan) } })
        if (isPaused()) return false
        if (!supplied) {
            bot.log("Could not obtain the minimum production supplies.")
            if (startup != null && isActionSafe() && startup.prepareMissing()) return false
            recordProductionOutcome(Reason.MATERIALS_UNAVAILABLE)
            stop()
            return false
        }
        if (!awaitActionSafety() || !trainingAllowed()) return false
        // Acquisition may suspend through travel/banking. Re-evaluate recipe levels, costs and ownership afterwards.
        if (startup != null) withdraw = withdraw()
        if (isTerminated() || isPaused()) return false
        if (!withdraw.all { bot.itemTracker.count(it.id) >= it.amount }) {
            bot.log("Bot does not have required withdraw items. Ending script.")
            recordProductionOutcome(Reason.WITHDRAWAL_FAILED)
            return false
        }
        if (planned == null && startup?.allowAcquisition != true && !bot.profitMode)
            BotTrainingSupplies.remember(bot, trainingGoal ?: trainingSkill, withdraw, productionTools,
                carriedBatch = startup != null)
        return true
    }

    final override suspend fun onBankRequested(initial: Boolean): Boolean {
        if (initial) {
            return plannedGoalAvailable()
        }
        if (bot.actions.size(ActionType.WEAK) > 0) {
            return false
        }
        settlePlannedProduction()
        afterProductionSettled()
        if (isPaused() || isTerminated()) return false
        if (!plannedGoalAvailable()) return false
        return onInventoryBankRequested()
    }

    final override suspend fun executeInZone(): Boolean {
        if (isPaused() || isTerminated()) return true
        if (!trainingAllowed()) return false
        if (!isActionSafe() || bot.actions.size(ActionType.WEAK) > 0) {
            // Bot is busy, no need to re-execute.
            return true
        }
        settlePlannedProduction()
        afterProductionSettled()
        if (isPaused() || isTerminated()) return true
        if (!plannedGoalAvailable()) return true
        if (failedProductionZone != null) {
            if (activeZone == failedProductionZone) {
                failures = 0
                return false
            }
            resetProductionFailures()
        }
        if (productionRetriesExhausted()) {
            recordProductionOutcome(exhaustedProductionReason())
            stop()
            return false
        }
        if (productionPlan != null && plannedBatch.isEmpty()) capturePlannedBatch()
        val accepted = onExecuteInZone()
        if (isActionSafe() && !isPaused() && !isTerminated() &&
            bot.actions.size(ActionType.WEAK) == 0 && failedProductionZone == activeZone && failedProductionZone != null) {
            // Reject only the site that was actually tried; stock and banking budgets remain intact.
            failures = 0
            return false
        }
        return accepted
    }

    final override suspend fun onBankOpen(initial: Boolean) {
        bankRequestCharged = false
        withdraw = bankWithdraw()
        productionPlan?.let { plan ->
            if (withdraw.none { it.id == plan.recipe.materials.keys.first() } ||
                !BotProductionPlanner.remainsUseful(bot, plan)) { stopPlannedProduction(); return }
            val maximum = plan.targets()
            withdraw = withdraw.mapNotNull { item ->
                val ceiling = if (item.id == 995 && plan.recipe.coinCost > 0L)
                    ProductionEconomics.saturatingMultiply(plan.recipe.coinCost, plan.remainingOperations.toLong())
                        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                else plan.recipe.materials[item.id]?.let { perOperation ->
                    (perOperation.toLong() * plan.remainingOperations).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                } ?: maximum[item.id] ?: item.amount
                val amount = minOf(item.amount, ceiling)
                if (amount > 0) Item(item.id, amount) else null
            }
        }
        if (isTerminated()) return
        if (withdraw.isEmpty()) {
            // Some harvesting visits need only empty inventory space after depositing their produce.
            bankFailures = 0
            if (verifiedProductionWithdrawals) cancelBankTrip()
            return
        }
        if (!bot.bank.containsAll(withdraw)) {
            bot.log("We no longer have the required withdraw items. Stopping script.")
            recordProductionOutcome(Reason.MATERIALS_UNAVAILABLE)
            stop()
            return
        }
        if (!awaitActionSafety(ActionSafety.NON_COMBAT)) return
        val withdrawn = withdrawBankItems(withdraw)
        if (!awaitActionSafety(ActionSafety.NON_COMBAT)) return
        if (!withdrawn) {
            bot.log("Could not withdraw required inventory items. Stopping script.")
            recordProductionOutcome(Reason.WITHDRAWAL_FAILED)
            stop()
        } else {
            bankFailures = 0
            if (verifiedProductionWithdrawals) cancelBankTrip()
            if (productionPlan != null) capturePlannedBatch()
        }
    }

    private fun capturePlannedBatch() {
        val plan = productionPlan ?: return
        plannedBatch = (plan.recipe.materials.keys + plan.recipe.products.keys)
            .associateWith { bot.inventory.computeAmountForId(it) }
    }

    /**
     * Settles complete native conversions after an action finishes or before inventory ownership can change.
     * The early first-input wake in attemptProduction never counts an entire recipe batch as already completed.
     */
    internal fun settlePlannedProduction() {
        val plan = productionPlan ?: return
        if (plannedBatch.isEmpty()) return
        val before = plannedBatch
        plannedBatch = emptyMap()
        val consumed = plan.recipe.materials.mapValues { (id, _) ->
            ((before[id] ?: 0) - bot.inventory.computeAmountForId(id)).coerceAtLeast(0).toLong()
        }
        val produced = plan.recipe.products.mapValues { (id, _) ->
            (bot.inventory.computeAmountForId(id) - (before[id] ?: 0)).coerceAtLeast(0).toLong()
        }
        val primary = plan.recipe.materials.entries.first()
        val operations = (consumed.getValue(primary.key) / primary.value).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val measuredOutput = (produced[plan.saleGuard?.itemId] ?: 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        plan.recordProduction(operations, measuredOutput)
        val product = plan.recipe.products.keys.firstOrNull()
        consumed.forEach { (id, amount) ->
            BotProductionMetrics.recordConversion(id, amount, if (id == primary.key) product else null,
                if (id == primary.key && product != null) produced.getValue(product) else 0L)
        }
        produced.filterKeys { it != product }.forEach { (id, amount) ->
            BotProductionMetrics.recordConversion(primary.key, 0L, id, amount)
        }
    }

    /**
     * Allows bounded native inventory maintenance after the last action settles, before a finite goal can stop.
     */
    protected open suspend fun afterProductionSettled() {}

    /**
     * Rejects interrupted compound rounds before initialization can purchase supplies again.
     */
    protected open fun inventorySupplyInitAllowed(resumed: Boolean): Boolean = true

    /**
     * Pauses interrupt native production before a temporary trade or other child can alter the measured inventory.
     */
    internal fun pausePlannedProduction() {
        if (productionPlan == null) return
        bot.actions.interruptWeak()
        settlePlannedProduction()
    }

    /**
     * Releases an ended owner's temporary shopping intent while a paused goal keeps its finite remaining allowance.
     */
    internal fun finishPlannedProduction(): Boolean {
        if (productionPlan?.saleGuard != null && !isPaused() && bot.scriptStack.current() === this)
            bot.actions.interruptWeak()
        settlePlannedProduction()
        productionPlan?.let {
            if (!isPaused() && !productionHandedOff) {
                recordProductionOutcome(plannedEndReason(it))
                BotTradeIntentions.clearProductionPlan(bot, it, this)
                it.saleGuard?.let { guard ->
                    val sale = NativeProductionSaleScript.create(bot, it, System.currentTimeMillis() + 180_000L)
                    if (sale != null) {
                        if (bot.scriptStack.current() === this) bot.scriptStack.softPushHead(sale)
                        else bot.scriptStack.pushHead(sale)
                        return true
                    }
                    NativeOutputDemand.release(guard.identity)
                    return true
                }
            }
        }
        return false
    }

    private fun stopPlannedProduction(reason: Reason = Reason.NO_LONGER_USEFUL) {
        productionPlan?.let { recordProductionOutcome(reason); BotTradeIntentions.clearProductionPlan(bot, it, this) }
        stop()
    }

    private fun plannedGoalAvailable(): Boolean {
        val plan = productionPlan ?: return true
        if (plan.remainingOperations == 0 && plan.hasNextStage() && plan.advanceStage()) {
            val next = BotProductionPlanner.continuePlan(bot, plan, remainingDuration())
            if (next != null) {
                productionHandedOff = true
                bot.scriptStack.softPushHead(next)
                stop()
            } else stopPlannedProduction(Reason.CONTINUATION_UNAVAILABLE)
            return false
        }
        if (plan.remainingOperations == 0 && plan.stockGoal != null) {
            val next = BotProductionPlanner.nextBatch(bot, plan, remainingDuration())
            if (next != null) {
                productionHandedOff = true
                BotTradeIntentions.clearProductionPlan(bot, plan, this)
                bot.scriptStack.softPushHead(next)
                stop()
            } else stopPlannedProduction(Reason.COMPLETED)
            return false
        }
        if (plan.remainingOperations > 0 && plan.deadline > System.currentTimeMillis() &&
            hasPlannedLevel(plan) &&
            BotCombatActionHandler.mayGainExperience(bot, plan.recipe.skill) &&
            (!plan.training || BotCombatActionHandler.wantsToTrain(bot, plan.goalSkill))) return true
        stopPlannedProduction(plannedEndReason(plan))
        return false
    }

    private suspend fun prepareVialRefillSupplies(plan: ProductionPlan): Boolean {
        if (!plannedGoalAvailable()) return false
        BotTradeIntentions.recordProductionPlan(bot, plan, this)
        if (!preparePlannedInputs(plan)) return false
        if (plan.targets().all { (id, amount) ->
                bot.inventory.computeNonDynamicAmountForId(id).toLong() +
                    bot.bank.computeNonDynamicAmountForId(id) >= amount
            } && BotProductionPlanner.remainsUseful(bot, plan)) return true
        stopPlannedProduction(Reason.MATERIALS_UNAVAILABLE)
        return false
    }

    protected open fun onPlannedAcquisition(plan: ProductionPlan) {}

    private suspend fun preparePlannedSupplies(plan: ProductionPlan): Boolean {
        if (plan.training && plannedGoalAvailable()) {
            val recipe = ProductionChainEconomics.aggregate(plan.stages)
            if (recipe != null) BotTrainingSupplies.remember(bot, plan.goalSkill,
                recipe.materials.map { (id, amount) -> Item(id, amount) }, recipe.tools)
        }
        if (!plan.allowAcquisition) {
            if (!plannedGoalAvailable()) return false
            if (!BotProductionPlanner.remainsUseful(bot, plan)) {
                stopPlannedProduction(Reason.MATERIALS_UNAVAILABLE)
                return false
            }
            BotTradeIntentions.recordProductionPlan(bot, plan, this)
            return true
        }
        if (plan.refillVials) return prepareVialRefillSupplies(plan)
        if (plan.fundedRune) return prepareFundedRuneEssence(plan)
        if (!plannedGoalAvailable() || !BotProductionPlanner.remainsUseful(bot, plan)) {
            stopPlannedProduction()
            return false
        }
        BotTradeIntentions.recordProductionPlan(bot, plan, this)
        val now = System.currentTimeMillis()
        if (plan.supplyDeadline == 0L) plan.supplyDeadline = minOf(plan.deadline, now + SUPPLY_TRIP_TIMEOUT.inWholeMilliseconds)
        suspend fun normalizeNotes(): Boolean {
            val hasNotes = plan.targets().keys.any { id ->
                val note = itemDef(id).notedId.orElse(-1)
                note >= 0 && bot.inventory.contains(note)
            }
            if (!hasNotes) return true
            val remaining = minOf(plan.deadline - System.currentTimeMillis(), SUPPLY_TRIP_TIMEOUT.inWholeMilliseconds)
            val normalized = withTimeoutOrNull(remaining.coerceAtLeast(1L)) {
                BankFetch.depositAll(bot).fetched
            } == true
            if (normalized && awaitActionSafety()) return true
            stopPlannedProduction()
            return false
        }
        if (!normalizeNotes()) return false
        val bankedRunecrafting = plan.training && plan.recipe.skill == SKILL_RUNECRAFTING
        val bankSupplies = bankedRunecrafting || plan.tiaraSale || plan.crystalKeyAssembly
        fun owned(id: Int) = bot.inventory.computeAmountForId(id).toLong() + bot.bank.computeAmountForId(id)
        fun supplied() = if (plan.recipes.size > 1 || plan.fixedTrainingBatch ||
            plan.mode == ProductionMode.PRODUCTION || plan.tiaraSale || plan.crystalKeyAssembly)
            plan.targets().all { (id, amount) -> owned(id) >= amount }
            else plan.recipe.materials.all { (id, amount) -> owned(id) >= amount } &&
                plan.recipe.tools.all { owned(it) > 0L }
        fun ready(): Boolean {
            if (!supplied()) return false
            if (plan.barPurchase != null && plan.completedOperations == 0) {
                val usable = plan.recipe.materials.minOf { (id, amount) -> owned(id) / amount }
                    .coerceAtMost(plan.operations.toLong()).toInt()
                plan.limitBarPurchaseBatch(usable)
            }
            return BotProductionPlanner.remainsUseful(bot, plan)
        }
        fun needsRunecraftingSupplies() = bankedRunecrafting && System.currentTimeMillis() < plan.supplyDeadline &&
            plan.targets().any { (id, target) -> owned(id) < target && id !in plan.attemptedMarketItems }
        suspend fun buyFromShops(): Boolean {
            if (!plan.fixedTrainingBatch) plan.shopAttempted = true
            withTimeoutOrNull((plan.supplyDeadline - System.currentTimeMillis()).coerceAtLeast(1L)) {
                if (awaitActionSafety() && BotProductionPlanner.remainsUseful(bot, plan))
                    handler.shop.obtainWantedItems(plan, bankSupplies = bankSupplies)
            }
            plan.shopAttempted = true
            return !bankSupplies || normalizeNotes()
        }
        if (!needsRunecraftingSupplies() && ready()) return true
        onPlannedAcquisition(plan)
        if (!awaitActionSafety() || System.currentTimeMillis() >= plan.supplyDeadline) {
            if (bankedRunecrafting && isActionSafe() && ready()) return true
            if ((plan.tiaraSale || plan.crystalKeyAssembly) && isActionSafe() && plan.useOwnedProductionBatch(::owned, owned(995)) && ready())
                return true
            if (queueMissingPlannedPreparation(plan)) return false
            if (isActionSafe() && !supplied() && BotProductionPlanner.remainsUseful(bot, plan))
                BotProductionPlanner.unavailable(bot, plan)
            stopPlannedProduction(if (System.currentTimeMillis() >= plan.supplyDeadline)
                Reason.ACQUISITION_EXHAUSTED else Reason.CANCELLED)
            return false
        }
        for ((id, target) in plan.targets()) {
            if (owned(id) >= target || !plan.attemptedMarketItems.add(id)) continue
            if (!BotProductionPlanner.remainsUseful(bot, plan)) break
            if (handler.shop.obtainWantedItem(plan, id, target, duration)) return false
        }
        if (!plan.shopAttempted && System.currentTimeMillis() < plan.supplyDeadline) {
            if (!buyFromShops()) return false
            if (ready()) return true
        }
        if (bankedRunecrafting && isActionSafe() && ready()) return true
        if (isActionSafe() && plan.useOwnedProductionBatch(::owned, minOf(plan.remainingCoins, owned(995))) && ready())
            return true
        if (queueMissingPlannedPreparation(plan)) return false
        if (isActionSafe() && !supplied() && BotProductionPlanner.remainsUseful(bot, plan))
            BotProductionPlanner.unavailable(bot, plan)
        stopPlannedProduction(if (System.currentTimeMillis() >= plan.supplyDeadline)
            Reason.ACQUISITION_EXHAUSTED else Reason.MATERIALS_UNAVAILABLE)
        return false
    }

    /**
     * Resumes one absolute supply window, including when the native buyer has to advertise again after a restart.
     */
    private suspend fun prepareFundedRuneEssence(plan: ProductionPlan): Boolean {
        if (!plannedGoalAvailable() || !awaitActionSafety()) return false
        val essence = plan.recipe.materials.keys.single()
        fun owned(id: Int): Long {
            val note = itemDef(id).notedId.orElse(-1)
            return bot.itemTracker.count(id).toLong() + if (note >= 0) bot.itemTracker.count(note) else 0
        }
        fun ready() = BotProductionPlanner.remainsUseful(bot, plan)
        suspend fun normalizeCarriedNotes(): Boolean {
            val note = itemDef(essence).notedId.orElse(-1)
            if (note < 0 || !bot.inventory.contains(note)) return true
            val remaining = plan.deadline - System.currentTimeMillis()
            if (remaining <= 0L) return false
            return withTimeoutOrNull(remaining) { BankFetch.depositAll(bot).fetched } == true
        }
        if (!ready()) {
            val allowance = minOf(60_000L, plan.deadline - System.currentTimeMillis()).coerceAtLeast(0L)
            if (allowance > 0L) waitFor(allowance.milliseconds) { !isActionSafe() || ready() }
        }
        if (!isActionSafe()) return false
        if (owned(essence) >= plan.target(essence) && ready()) return normalizeCarriedNotes()
        if (BotProductionPlanner.runeInputPurchaseAllowed(bot, plan) && plan.remainingCoins > 0L) {
            // A visit can end early if its market fills or its route becomes unavailable.
            if (essence in plan.attemptedMarketItems && owned(essence) == 0L) waitFor(10.seconds) {
                !isActionSafe() || System.currentTimeMillis() >= plan.supplyDeadline
            }
            if (!isActionSafe()) return false
            if (owned(essence) == 0L || essence !in plan.attemptedMarketItems) {
                onPlannedAcquisition(plan)
                BotTradeIntentions.recordProductionPlan(bot, plan, this)
                plan.attemptedMarketItems += essence
                if (handler.shop.obtainWantedItem(plan, essence, plan.target(essence), remainingDuration())) return false
            }
        }
        if (plan.useOwnedProductionBatch(::owned, bot.totalItemAmount(995).toLong()) && ready()) return normalizeCarriedNotes()
        stopPlannedProduction(Reason.ACQUISITION_EXHAUSTED)
        return false
    }

    private fun queueMissingPlannedPreparation(plan: ProductionPlan): Boolean {
        if (!isActionSafe() || plan.deadline <= System.currentTimeMillis()) return false
        if (allowsLegacyContinuation()) {
            val collection = BotProductionPlanner.collectTrainingLogs(bot, plan.goalSkill,
                bot.skill(plan.goalSkill).staticLevel, remainingDuration(), plan)
            if (collection != null) {
                bot.scriptStack.softPushHead(collection)
                stopPlannedProduction(Reason.MATERIALS_UNAVAILABLE)
                return true
            }
        }
        return prepareMissingPlannedSupplies(plan)
    }

    /**
     * @return Whether this script can queue independent follow-up work outside its production plan.
     */
    protected fun allowsLegacyContinuation(): Boolean = !BotAim.ownsStep(bot, this)

    /**
     * A [ProductionContinuation] that reads this session's BotAim ownership, pause, retry, safety and duration state.
     */
    protected fun productionContinuation(): ProductionContinuation =
        ProductionContinuation(bot, object : ProductionContinuation.Session {
            override fun allowsIndependentContinuation() = allowsLegacyContinuation()
            override fun isPaused() = this@InventoryBotScript.isPaused()
            override fun isTerminated() = this@InventoryBotScript.isTerminated()
            override fun productionRetriesExhausted() = this@InventoryBotScript.productionRetriesExhausted()
            override fun isActionSafe() = this@InventoryBotScript.isActionSafe()
            override fun remainingDuration() = this@InventoryBotScript.remainingDuration()
        })

    /**
     * Queues one native prerequisite using owned supplies when bounded shopping cannot complete this same goal.
     * Returning true means the caller queued a child; the current finite guard and absolute deadline stay owned.
     */
    protected open fun prepareMissingPlannedSupplies(plan: ProductionPlan): Boolean = false

    /**
     * Runs the quoted native prerequisite before ordinary acquisition can pursue its processed input.
     */
    protected open suspend fun preparePlannedInputs(plan: ProductionPlan): Boolean = true

    /**
     * Returns the items this script should withdraw from the bank.
     *
     * @return The items needed for one inventory-processing cycle.
     */
    abstract fun withdraw(): List<Item>

    /**
     * Protects an active or paused session's planned inputs from emergency bank sales. Owned-stock relief sessions
     * intentionally consume their materials and reserve only their reusable tools.
     */
    internal fun bankSpaceProtectedItems(): Set<Int> =
        if (ownedSuppliesOnly) productionTools else withdraw.mapTo(HashSet()) { it.id }

    /** Supplies for this banking cycle; fixed-recipe scripts retain the initial list by default. */
    // TODO rename to setWithdraw or something else
    protected open fun bankWithdraw(): List<Item> = withdraw

    /**
     * Withdraws the current batch. Subclasses may select a banking mode or bound their own withdrawal attempt.
     *
     * Returning false ends the script instead of continuing with an incomplete inventory.
     */
    protected open suspend fun withdrawBankItems(items: List<Item>): Boolean {
        if (!verifiedProductionWithdrawals) return handler.banking.withdrawAll(items)
        return withTimeoutOrNull(15_000) {
            handler.banking.clickBankingMode(false)
            isActionSafe(ActionSafety.NON_COMBAT) && handler.banking.withdrawAll(items) && bot.inventory.containsAll(items)
        } == true
    }

    /**
     * Executes one activity-specific cycle inside the active zone.
     *
     * Subclasses should perform their main interaction here, such as using an item, interacting with an object, or
     * clicking a make-item dialogue.
     *
     * @return `true` if this zone should remain active, or `false` if the script should abandon it.
     */
    open suspend fun onExecuteInZone(): Boolean {
        return true
    }

    /**
     * Returns whether this script needs another banking trip after the initial setup.
     *
     * Subclasses usually return `true` when the required material is missing, the inventory is full, or the current
     * production cycle has finished.
     *
     * @return `true` if the script should bank.
     */
    open suspend fun onInventoryBankRequested(): Boolean {
        return true
    }
}
