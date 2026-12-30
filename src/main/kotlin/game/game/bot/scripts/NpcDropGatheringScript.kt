package game.bot.scripts

import api.bot.action.trading.BotMarketCooldown
import api.bot.action.trading.BotMarketplace
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePrice
import api.bot.action.trading.BotTradePurpose
import api.bot.bank.Supply
import api.bot.zone.SubZone
import api.bot.script.EquipmentDropPlan
import api.bot.script.BotAim
import engine.bot.coordinator.CombatCoordinator
import engine.bot.coordinator.skill.PrayerScriptFactory
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.PrayerStage
import game.bot.scripts.skills.PrayerBoneStock
import game.skill.prayer.Bone
import kotlin.time.Duration.Companion.milliseconds
import api.bot.webwalk.plan.BankAccess
import api.predef.ext.totalItemAmount
import com.google.common.collect.ImmutableSetMultimap
import com.google.common.collect.SetMultimap
import com.google.gson.JsonObject
import engine.bot.gear.BotGearLocator
import engine.bot.gear.BotGearPurpose
import engine.bot.coordinator.EquipmentDropJobs
import engine.bot.coordinator.EquipmentDropSources
import game.bot.scripts.NpcCombatScript.Companion.NpcCombatData
import game.bot.scripts.trading.TradeBotScript
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType
import game.player.item.consume.food.Food
import game.obj.entrances.BrimhavenDungeonAccess
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.combat.CombatAction
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull
import java.util.IdentityHashMap

/**
 * Kills named NPCs in supplied camps and banks one selected drop until the bot owns [stockTarget].
 * The inherited combat trip equips owned gear and brings food; this session never buries collected bones.
 * A profit outing advertises available stock through the normal player marketplace after banking or completion.
 * Regular Prayer bone hunts end at combat level 30, including saved visits.
 *
 * @property itemId The unnoted item collected from NPC drops.
 * @property stockTarget Total banked and carried stock at which the trip ends.
 * @property sellOnCompletion Whether to offer the gathered item for sale.
 * @author lare96
 */
open class NpcDropGatheringScript(
    bot: Bot,
    val itemId: Int,
    val stockTarget: Int,
    duration: Duration,
    zones: MutableList<SubZone>,
    private val targetNames: SetMultimap<SubZone, String>,
    val sellOnCompletion: Boolean = true,
    private val slayerTask: SlayerTaskType? = null,
    private val slayerMaster: SlayerMaster? = null,
    val equipmentPlan: EquipmentDropPlan? = null,
    monsterRequirement: SlayerTaskType? = null
) : NpcCombatScript(bot, duration, zones, targetNames, BotGearPurpose.MELEE, null,
    slayerTask, slayerMaster, monsterRequirement = monsterRequirement) {

    /**
     * Persists the exact target and NPC restrictions alongside the inherited combat session.
     *
     * @author lare96
     */
    class DropGatheringData : NpcCombatData() {
        var itemId = -1
        var stockTarget = 0
        var sellOnCompletion = true
        var equipmentPlan: EquipmentDropPlan? = null
        var prayerResumeMillis = 0L
        var prayerOpeningStock = 0

        override fun load(data: JsonObject) {
            super.load(data)
            itemId = data.get("item_id")?.asInt ?: -1
            stockTarget = data.get("stock_target")?.asInt ?: 0
            sellOnCompletion = data.get("sell_on_completion")?.asBoolean ?: true
            equipmentPlan = data.getAsJsonObject("equipment_drop_plan")?.let(EquipmentDropPlan::load)
            prayerResumeMillis = data.get("prayer_resume_millis")?.asLong ?: 0L
            prayerOpeningStock = data.get("prayer_opening_stock")?.asInt ?: 0
        }

        override fun save(data: JsonObject) {
            super.save(data)
            data.addProperty("item_id", itemId)
            data.addProperty("stock_target", stockTarget)
            data.addProperty("sell_on_completion", sellOnCompletion)
            equipmentPlan?.let { data.add("equipment_drop_plan", it.save()) }
            if (prayerResumeMillis > 0) {
                data.addProperty("prayer_resume_millis", prayerResumeMillis)
                data.addProperty("prayer_opening_stock", prayerOpeningStock)
            }
        }
    }

    constructor(bot: Bot, data: DropGatheringData) : this(bot, data.itemId, data.stockTarget,
        data.duration, data.zones, data.names, data.sellOnCompletion, data.slayerTask, data.slayerMaster,
        data.equipmentPlan, data.monsterRequirement) {
        prayerResumeMillis = data.prayerResumeMillis
        prayerOpeningStock = data.prayerOpeningStock
    }

    internal val isGreenDragonProfitTrip = sellOnCompletion && equipmentPlan == null &&
        slayerTask == null && originalZones.singleOrNull() == SubZone.GREEN_DRAGONS
    internal val greenDragonLog = if (isGreenDragonProfitTrip) GreenDragonTripLog(this) else null

    private var prayerResumeMillis = 0L
    private var prayerOpeningStock = 0

    internal fun resumePrayer(duration: Duration, openingStock: Int) {
        prayerResumeMillis = duration.inWholeMilliseconds
        prayerOpeningStock = openingStock
    }

    private val engagedLives = IdentityHashMap<Npc, Int>()
    private val creditedLives = IdentityHashMap<Npc, Int>()
    private var finalLootPending = false

    override val needsMonsterTrip: Boolean get() = prayerResumeMillis > 0L || super.needsMonsterTrip

    override val ownedCombatSuppliesOnly: Boolean get() = equipmentPlan != null

    override val exclusiveNpcIds: Set<Int>? get() = equipmentPlan?.takeIf { itemId == EquipmentDropSources.ICE_GLOVES }
        ?.let { EquipmentDropSources.find(it.sourceKey)?.npcIds }

    override val targetSearchTimeout: Duration get() = if (equipmentPlan != null) 45.seconds else super.targetSearchTimeout

    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean {
        val plan = equipmentPlan
        if (plan == null) {
            greenDragonLog?.stage("walking")
            val reached = super.travelToWorkZone(zone, bank)
            greenDragonLog?.walkingEnded(reached)
            return reached
        }
        val remaining = plan.deadline - System.currentTimeMillis()
        if (remaining <= 0L || !EquipmentDropJobs.valid(bot, plan)) return false
        return withTimeoutOrNull(remaining) {
            handler.webWalkTo(zone, bank = BankAccess.NONE, fallback = false)
        } == true
    }

    internal fun observeEquipmentSupplies() {
        val plan = equipmentPlan ?: return
        plan.observe(plan.supplies.keys.associateWith { bot.totalItemAmount(it) }, bot.totalItemAmount(995).toLong())
    }

    override fun combatActivityAllowed(): Boolean {
        val plan = equipmentPlan ?: return true
        observeEquipmentSupplies()
        return !goalReached() && boundedFoodOnly() && EquipmentDropJobs.valid(bot, plan)
    }

    private fun boundedFoodOnly(): Boolean = equipmentPlan?.let { plan ->
        bot.inventory.filterNotNull().none { it.id in Food.ID_TO_FOOD && it.id !in plan.supplies }
    } != false

    /**
     * Stops this supplier's native offensive action before surrendering control to ordinary defensive responses.
     */
    internal fun stopEquipmentCombat() {
        bot.combat.target = null
        bot.combat.autoRetaliateTarget = null
        bot.combat.setFirstAttack(null)
        bot.actions.getAll(CombatAction::class.java).forEach { it.interrupt() }
        bot.reflex.isDisableCombatReflex = false
    }

    override suspend fun withdrawBoundedFood(): Boolean {
        val plan = equipmentPlan ?: return false
        val source = EquipmentDropSources.find(plan.sourceKey) ?: return false
        observeEquipmentSupplies()
        if (!EquipmentDropJobs.valid(bot, plan) || !bot.bank.isOpen) return false
        if (source.zone == SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS && source.zone !in bot.subZones &&
            !BrimhavenDungeonAccess.hasPaid(bot)) {
            if (plan.spentCoins > 0L || plan.exposure + BrimhavenDungeonAccess.FEE > plan.maximumCoins) return false
            val missing = (BrimhavenDungeonAccess.FEE - bot.inventory.computeAmountForId(995)).coerceAtLeast(0)
            if (missing > 0 && !handler.banking.withdrawUnnoted(Item(995, missing)) {
                    !isPaused() && !isTerminated() && EquipmentDropJobs.valid(bot, plan)
                }) return false
            if (bot.inventory.computeAmountForId(995) < BrimhavenDungeonAccess.FEE) return false
        }
        for (id in plan.supplies.keys) {
            val count = minOf(plan.remainingSupply(id), bot.totalItemAmount(id), 20)
            val minimum = if (source.zone == SubZone.ASGARNIAN_WYVERNS) 20 else minOf(source.minimumFoodCount, count)
            if (count < maxOf(1, minimum)) return false
            val missing = (count - bot.inventory.computeAmountForId(id)).coerceAtLeast(0)
            if (missing > 0 && !handler.banking.withdrawUnnoted(Item(id, missing)) {
                    !isPaused() && !isTerminated() && EquipmentDropJobs.valid(bot, plan)
                }) return false
            if (bot.inventory.computeAmountForId(id) < minimum) return false
        }
        return true
    }

    /**
     * Only the native death callback with the credited killer can advance the saved kill counter.
     */
    internal fun creditedEquipmentKill(npc: Npc) {
        val plan = equipmentPlan ?: return
        if (npc.isAlive) return
        if (engagedLives[npc] != npc.spawnCount || creditedLives[npc] == npc.spawnCount) return
        val source = EquipmentDropSources.find(plan.sourceKey) ?: return
        if (npc.id !in source.npcIds || npc.basePosition !in source.zone.area) return
        creditedLives[npc] = npc.spawnCount
        plan.creditedKill()
        finalLootPending = true
    }

    override suspend fun interactWithTarget(option: Int, target: Npc): Boolean {
        val plan = equipmentPlan
        if (plan != null && engagedLives[target] != target.spawnCount) {
            if (!combatActivityAllowed() || !plan.engage()) return false
            engagedLives[target] = target.spawnCount
        }
        val interacted = super.interactWithTarget(option, target)
        if (interacted) greenDragonLog?.stage("engaged")
        return interacted
    }

    private fun goalReached(): Boolean = bot.totalItemAmount(itemId) >= stockTarget

    private val notedItemId: Int get() = api.predef.itemDef(itemId).notedId.orElse(-1)

    private fun carryingResource(): Boolean = itemId in bot.inventory ||
        notedItemId in bot.inventory

    private fun huntAllowed(): Boolean =
        prayerResumeMillis == 0L || CombatCoordinator.canHuntPrayerBone(bot.combatLevel, itemId)

    /**
     * Keeps the current trip and its progress when older saves contain repeated coverage orders.
     */
    internal fun discardDuplicateTrips() {
        if (!isGreenDragonProfitTrip || bot.scriptStack.current() !== this) return
        for (other in bot.scriptStack.scripts.drop(1)) {
            if (other is NpcDropGatheringScript && other.isGreenDragonProfitTrip &&
                other.isIdle() && other.profitGathering == null && other.trainingGoal == null) {
                bot.scriptStack.discard(other)
                greenDragonLog?.report("duplicate_removed")
            }
        }
    }

    override suspend fun onInit(resumed: Boolean): Boolean {
        greenDragonLog?.let { log ->
            if (!resumed) discardDuplicateTrips()
            log.stage(if (resumed) "resuming" else "preparing")
        }
        if (!huntAllowed()) return false
        if (prayerResumeMillis > 0 && itemId in Bone.ID_TO_BONE) {
            PrayerBoneStock.earmark(bot, itemId, stockTarget.coerceAtMost(500))
        }
        val plan = equipmentPlan
        if (plan != null) {
            if (!boundedFoodOnly()) return false
            val source = EquipmentDropSources.find(plan.sourceKey) ?: return false
            observeEquipmentSupplies()
            if (plan.itemId != itemId || plan.stockTarget != stockTarget || originalZones != listOf(source.zone) ||
                plan.supplies.size != 1 || plan.supplies.values.any { it !in 1..20 } ||
                plan.supplies.keys.any { (Food.ID_TO_FOOD[it]?.heal ?: 0) < source.minimumFoodHeal } ||
                monsterRequirement != source.monster || slayerTask != null || slayerMaster != null ||
                targetNames[source.zone].toSet() != source.names || !EquipmentDropJobs.acquire(bot, plan, source)) return false
            if (!EquipmentDropJobs.valid(bot, plan)) {
                EquipmentDropJobs.release(bot, plan)
                return false
            }
            EquipmentDropJobs.attach(bot, this)
        }
        return ItemDefinition.isIdValid(itemId) && stockTarget > 0 && originalZones.isNotEmpty() &&
            originalZones.all { targetNames[it].isNotEmpty() } &&
            ((slayerTask == null) == (slayerMaster == null)) &&
            super.onInit(resumed)
    }

    override suspend fun onEquipmentFailed(equipmentLocator: BotGearLocator) {
        greenDragonLog?.stage("gear_failed")
        super.onEquipmentFailed(equipmentLocator)
    }

    override suspend fun onBankRequestedTargeting(initial: Boolean): Boolean {
        greenDragonLog?.stage(if (initial) "initial_banking" else "returning_to_bank")
        return super.onBankRequestedTargeting(initial)
    }

    override suspend fun onBankOpen(initial: Boolean) {
        greenDragonLog?.stage("restocking")
        super.onBankOpen(initial)
    }

    override suspend fun onBankCantHelp(supply: Supply) {
        greenDragonLog?.report("missing_supply:${supply.what}")
        super.onBankCantHelp(supply)
    }

    override fun wildernessNotingItems(): Set<Int> = setOf(itemId)

    override fun isLoot(item: GroundItem): Boolean =
        (item.id == itemId || item.id == notedItemId) && !goalReached() &&
            (equipmentPlan == null || handler.loot.isNearbyPublicNpcDrop(item) ||
                !item.view.isGlobal && item.view.any { it === bot })

    override fun buryLootedBones(): Boolean = false

    override suspend fun onAssignFocus(newFocus: Npc): Boolean {
        val plan = equipmentPlan
        if (plan != null) {
            val source = EquipmentDropSources.find(plan.sourceKey) ?: return false
            if (newFocus.id !in source.npcIds || newFocus.basePosition !in source.zone.area ||
                !combatActivityAllowed() || engagedLives[newFocus] != newFocus.spawnCount &&
                plan.engagements >= EquipmentDropPlan.MAX_KILLS) return false
        }
        if (bot.inventory.isFull || goalReached()) {
            bankToUnload()
            return false
        }
        return super.onAssignFocus(newFocus)
    }

    override suspend fun beforeZoneWork(): Boolean {
        if (!huntAllowed()) {
            queuePrayerTraining()
            stop()
            return true
        }
        val plan = equipmentPlan
        if (plan != null) {
            observeEquipmentSupplies()
            // Give a final real kill its ordinary pickup pass before the saved cap ends combat.
            if (finalLootPending && bot.isAlive && System.currentTimeMillis() < plan.deadline) {
                finalLootPending = false
                lootItems()
            }
            if (!goalReached() && (!EquipmentDropJobs.valid(bot, plan) ||
                    plan.engagements >= EquipmentDropPlan.MAX_KILLS && !bot.combat.inCombat())) {
                bot.combat.target = null
                stop()
                return true
            }
        }
        if (goalReached()) {
            collectCreditedLoot()
            if (carryingResource()) {
                bankToUnload()
            } else {
                queueSale()
                queuePrayerTraining()
                stop()
                return true
            }
        }
        return super.beforeZoneWork()
    }

    override suspend fun beforeKitTopUp(initial: Boolean): Boolean {
        greenDragonLog?.stage("bank_open")
        if (goalReached()) {
            queueSale()
            queuePrayerTraining()
            stop()
            return false
        }
        return super.beforeKitTopUp(initial)
    }

    override suspend fun completed() {
        queueSale()
        queuePrayerTraining()
    }

    private fun queuePrayerTraining() {
        if (prayerResumeMillis > 0 && !BotAim.ownsStep(bot, this)) {
            val bone = Bone.ID_TO_BONE[itemId] ?: return
            val gained = bot.totalItemAmount(itemId) - prayerOpeningStock
            val budget = prayerResumeMillis.milliseconds
            prayerResumeMillis = 0
            if (gained > 0) BotProductionMetrics.recordPrayer(PrayerStage.BONES_GATHERED, gained.toLong())
            else PrayerBoneStock.release(bot, itemId)
            if (PrayerBoneStock.owned(bot, itemId) == 0) return
            PrayerScriptFactory.ownedTraining(bot, budget, bone)?.let {
                it.trainingGoal = api.predef.SKILL_PRAYER
                bot.scriptStack.softPushHead(it)
            }
        }
    }

    override suspend fun finish() {
        greenDragonLog?.stage(when {
            isPaused() -> "paused"
            goalReached() -> "stock_target_met"
            isTerminated() -> "stopped"
            else -> "ended"
        })
        equipmentPlan?.let { plan ->
            stopEquipmentCombat()
            observeEquipmentSupplies()
            EquipmentDropJobs.release(bot, plan)
            if (!isPaused()) plan.end()
        }
        super.finish()
    }

    private fun queueSale() {
        equipmentPlan?.let { if (it.personal || bot.totalItemAmount(itemId) <= it.startingStock) return }
        if (!sellOnCompletion || !BotMarketCooldown.ready(bot, BotTradePurpose.SELL)) return
        val quote = BotTradeManager.computeTargetedSaleItem(bot, BotTradePrice.computePriceStrategy(bot), itemId)
        if (quote != null && quote.totalPrice().toLong() >= BotTradeManager.MINIMUM_OFFER_VALUE) {
            bot.scriptStack.softPushHead(TradeBotScript(bot, BotTradePurpose.SELL,
                BotMarketplace.select(bot), saleTarget = itemId))
        }
    }

    override fun snapshot(): DropGatheringData = DropGatheringData().also {
        it.itemId = itemId
        it.stockTarget = stockTarget
        it.sellOnCompletion = sellOnCompletion
        it.prayerResumeMillis = prayerResumeMillis
        it.prayerOpeningStock = prayerOpeningStock
        observeEquipmentSupplies()
        it.equipmentPlan = equipmentPlan
        it.monsterRequirement = monsterRequirement
        it.slayerTask = slayerTask
        it.slayerMaster = slayerMaster
        it.duration = duration
        it.zones = originalZones.toMutableList()
        it.names = ImmutableSetMultimap.copyOf(targetNames)
    }
}
