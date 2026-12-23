package engine.bot.coordinator

import api.bot.action.BotCombatActionHandler
import api.bot.action.BotPyramidTravel
import api.bot.action.CombatLoadout
import api.bot.isRealBot
import api.bot.script.BotScript.ActionSafety
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePurpose
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.EquipmentDropPlan
import api.bot.zone.SubZone
import api.predef.equipDef
import api.predef.ext.totalItemAmount
import api.predef.SKILL_MAGIC
import api.predef.prayer
import api.predef.slayer
import api.predef.strength
import com.google.common.collect.ImmutableSetMultimap
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.combat.prayer.CombatPrayer
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.AncientStaffHuntBotScript
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.NpcDropGatheringScript
import game.bot.scripts.combat.npc.SlayerKit
import game.player.item.consume.food.Food
import game.npc.spawn.shantayPass.ShantayPass
import io.luna.game.model.EntityState
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.task.Task
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.time.Duration.Companion.milliseconds

/**
 * Admits one optional genuine equipment supplier per reviewed camp using owned kits and finite physical supplies.
 * Personal needs remain distinct from funded resale; an unbacked wish or expected rare drop is never spendable cash.
 * All state belongs to the game thread and leases recover at the saved absolute trip deadline.
 *
 * @author lare96
 */
internal object EquipmentDropJobs {

    /**
     * A camp reservation limits added supplier activity without reserving native NPCs from other players.
     *
     * @author lare96
     */
    private data class Lease(val owner: String, val plan: String, val until: Long, val itemId: Int)

    private val leases = HashMap<SubZone, Lease>()
    private val active = IdentityHashMap<Bot, NpcDropGatheringScript>()
    private val watchdogs = IdentityHashMap<Bot, Task>()
    private const val ICE_QUEEN_GUARD = 145

    /**
     * Books a personal first-copy hunt after the calling coordinator's roll.
     */
    fun ancientStaffCandidate(bot: Bot): AncientStaffHuntBotScript? {
        if (!ancientStaffEligible(bot) || bot.totalItemAmount(EquipmentDropSources.ANCIENT_STAFF) != 0 ||
            bot.inWilderness() || !ActionSafety.NON_COMBAT.allows(bot) || !BotPyramidTravel.canSupplyPass(bot)) return null
        return candidate(bot, System.currentTimeMillis(), personalOnly = true,
            ancientStaffOnly = true) as? AncientStaffHuntBotScript
    }

    private fun ancientStaffEligible(bot: Bot): Boolean =
        bot.isRealBot() && !bot.isConnectedPlayer && !bot.isTemporary && !bot.client.isPendingLogout &&
            bot.state == EntityState.ACTIVE && !bot.preferences.isSkiller &&
            BotCombatActionHandler.canUseAncients(bot) && BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC) &&
            equipDef(EquipmentDropSources.ANCIENT_STAFF).meetsAllRequirements(bot)

    /**
     * Admission checks a small prebuilt source list at an ordinary activity boundary, never scanning player holdings.
     */
    fun candidate(bot: Bot, now: Long = System.currentTimeMillis(), personalOnly: Boolean = false): NpcDropGatheringScript? =
        candidate(bot, now, personalOnly, ancientStaffOnly = false)

    private fun candidate(bot: Bot, now: Long, personalOnly: Boolean,
                          ancientStaffOnly: Boolean): NpcDropGatheringScript? {
        if (bot.preferences.isSkiller || !bot.isAlive || bot.combat.inCombat()) return null
        expire(now)
        val personalTargets = BotTradeIntentions.generatedEquipmentAspirations(bot)
        val retained = BotTradeIntentions.retainedStock(bot)
        val purse = bot.totalItemAmount(995).toLong()
        val allowance = (BotTradeManager.transferableAmount(bot, 995).toDouble() *
            BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong()
        val candidates = EquipmentDropSources.all()
            .filter { (it.itemId == EquipmentDropSources.ANCIENT_STAFF) == ancientStaffOnly }
            .shuffled().sortedByDescending { it.itemId in personalTargets }
        for (source in candidates) {
            if (source.zone in leases) continue
            val owned = bot.totalItemAmount(source.itemId)
            if (owned == Int.MAX_VALUE) continue
            val personal = when {
                ancientStaffOnly -> true
                source.itemId == EquipmentDropSources.ICE_GLOVES -> owned == 0
                else -> source.itemId in personalTargets ||
                    BotTradeIntentions.hasUnmetPersonalSupplyDemand(bot, source.itemId)
            }
            if (personalOnly && !personal || source.itemId == EquipmentDropSources.ICE_GLOVES && !personal) continue
            val reserve = maxOf(retained[source.itemId] ?: 0,
                if (BotTradeIntentions.wouldRetainFirstEquipment(bot, source.itemId)) 1 else 0)
            if (!personal && owned != reserve) continue
            val loadout = loadout(bot, source) ?: continue
            if (!personal && loadout.gear.filterNotNull().any {
                    game.item.degradable.DegradableEquipmentHandler.getDegradable(it) != null ||
                        it in setOf(2550, 2570)
                }) continue
            val carriedFood = bot.inventory.filterNotNull().filter { it.id in Food.ID_TO_FOOD }.map { it.id }.distinct()
            if (carriedFood.size > 1) continue
            val food = Food.ID_TO_FOOD.values.distinctBy { it.id }.filter {
                (carriedFood.isEmpty() || it.id == carriedFood.single()) &&
                it.heal >= source.minimumFoodHeal && bot.totalItemAmount(it.id) >= source.minimumFoodCount
            }.minByOrNull { it.heal } ?: continue
            val foodCount = minOf(20, bot.totalItemAmount(food.id))
            // Customer hunts account for consumed food using a conservative guide price.
            val price = if (personal) 0L else bot.world.economy.getPrice(food.id).coerceAtLeast(1L)
            val travelCoins = when (source.zone) {
                SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS -> 875L
                SubZone.JALDRAOCHT_PYRAMID_MUMMIES -> if (bot.totalItemAmount(ShantayPass.PASS) == 0)
                    BotPyramidTravel.PASS_BUDGET.toLong() else 0L
                else -> 0L
            }
            val cost = price * foodCount + travelCoins
            if (travelCoins > allowance || cost > allowance) continue
            var minimumBid = 0
            if (!personal) {
                val bid = NativeOutputDemand.depth(bot, source.itemId, now).firstOrNull {
                    it.unitPrice in 1L..Int.MAX_VALUE.toLong()
                } ?: continue
                val averageHit = maxOf(1.0, bot.strength.level / 16.0)
                val ticks = ceil(source.hitpoints / averageHit) * 4.0 + 12.0
                val kills = minOf(EquipmentDropPlan.MAX_KILLS, (900.0 / ticks).toInt()).coerceAtLeast(1)
                val expected = (1.0 - (1.0 - source.chance).pow(kills)) * bid.unitPrice
                if (expected <= cost + 500L) continue
                minimumBid = bid.unitPrice.toInt()
            }
            val plan = EquipmentDropPlan(source.key, source.itemId, personal, owned,
                now + EquipmentDropPlan.MAX_MILLIS, allowance, mapOf(food.id to foodCount),
                mapOf(food.id to price), purse, lastOwned = mapOf(food.id to bot.totalItemAmount(food.id)),
                minimumBid = minimumBid)
            if (!acquire(bot, plan, source, now)) continue
            if (ancientStaffOnly) return AncientStaffHuntBotScript(bot, plan)
            val names = ImmutableSetMultimap.builder<SubZone, String>()
                .putAll(source.zone, source.names).build()
            return NpcDropGatheringScript(bot, source.itemId, plan.stockTarget,
                EquipmentDropPlan.MAX_MILLIS.milliseconds, mutableListOf(source.zone), names,
                sellOnCompletion = !personal, equipmentPlan = plan, monsterRequirement = source.monster)
        }
        return null
    }

    /**
     * Uses actual native capability and owned protection independently of any Slayer assignment the bot may hold. Asked
     * only while the bot picks a job for an item it wants for itself, so it also wants each travel tool of the source's
     * camp that it owns nowhere, and its errands get it ([NpcCombatScript.missingTravelTools]).
     */
    internal fun loadout(bot: Bot, source: EquipmentDropSources.Source): CombatLoadout? {
        if (!bot.isAlive || source.zone.entryBlocker(bot) != null ||
            CombatCoordinator.combatReadiness(bot, BotGearPurpose.MELEE) < source.minimumReadiness ||
            source.monster?.let { bot.slayer.level < it.level } == true ||
            !NpcCombatScript.campSuppliesOwned(bot, source.zone)) return null
        val selected = SlayerKit.loadout(bot, BotGearPurpose.MELEE, source.monster,
            nativeRules = true) ?: return null
        val weapon = selected.gear[Equipment.WEAPON] ?: return null
        if (!bot.itemTracker.contains(weapon) ||
            NpcCombatScript.missingTravelTools(bot, source.zone, want = true).isNotEmpty()) return null
        if (source.zone == SubZone.JALDRAOCHT_PYRAMID_MUMMIES &&
            (!BotPyramidTravel.canSupplyPass(bot) || !mummyProtectionReady(bot, selected))) return null
        return selected
    }

    /**
     * The pyramid mummies can hit 24. Bring armour for both body slots or usable melee protection.
     */
    private fun mummyProtectionReady(bot: Bot, loadout: CombatLoadout): Boolean {
        if (bot.prayer.staticLevel >= CombatPrayer.PROTECT_FROM_MELEE.level && bot.prayer.level > 0) return true
        return listOf(Equipment.CHEST, Equipment.LEGS).all { slot ->
            val id = loadout.gear[slot] ?: return@all false
            val armour = equipDef(id)
            armour.getBonus(Equipment.EquipmentBonus.STAB_DEFENCE.index) > 0 &&
                armour.getBonus(Equipment.EquipmentBonus.SLASH_DEFENCE.index) > 0 &&
                armour.getBonus(Equipment.EquipmentBonus.CRUSH_DEFENCE.index) > 0
        }
    }

    fun acquire(bot: Bot, plan: EquipmentDropPlan, source: EquipmentDropSources.Source,
                now: Long = System.currentTimeMillis()): Boolean {
        expire(now)
        if (plan.ended || now >= plan.deadline || plan.deadline - now > EquipmentDropPlan.MAX_MILLIS ||
            plan.sourceKey != source.key || plan.itemId != source.itemId) return false
        val current = leases[source.zone]
        val owner = bot.username.orEmpty()
        if (current != null && (current.owner != owner || current.plan != plan.identity)) return false
        if (!plan.personal && !NativeOutputDemand.reserve(bot, plan.identity,
                mapOf(plan.itemId to 1L), plan.deadline, mapOf(plan.itemId to plan.minimumBid.toLong()))) return false
        leases[source.zone] = Lease(owner, plan.identity, plan.deadline, plan.itemId)
        return true
    }

    fun attach(bot: Bot, script: NpcDropGatheringScript) {
        active[bot] = script
        watchdogs.remove(bot)?.cancel()
        val plan = script.equipmentPlan ?: return
        val watchdog = object : Task(1) {
            override fun execute() {
                if (active[bot] !== script) {
                    if (watchdogs[bot] === this) watchdogs.remove(bot)
                    cancel()
                    return
                }
                script.observeEquipmentSupplies()
                if (System.currentTimeMillis() >= plan.deadline || !bot.isAlive || plan.exposure > plan.maximumCoins) {
                    plan.end()
                    script.stopEquipmentCombat()
                    release(bot, plan)
                    script.stop()
                } else if (script.isPaused()) release(bot, plan)
            }
        }
        watchdogs[bot] = watchdog
        bot.world.schedule(watchdog)
    }

    fun release(bot: Bot, plan: EquipmentDropPlan) {
        val zone = EquipmentDropSources.find(plan.sourceKey)?.zone
        if (zone != null && leases[zone]?.let { it.owner == bot.username.orEmpty() && it.plan == plan.identity } == true)
            leases.remove(zone)
        if (!plan.personal) NativeOutputDemand.release(plan.identity)
        if (active[bot]?.equipmentPlan === plan) {
            active.remove(bot)
            watchdogs.remove(bot)?.cancel()
        }
    }

    fun valid(bot: Bot, plan: EquipmentDropPlan, now: Long = System.currentTimeMillis()): Boolean {
        val source = EquipmentDropSources.find(plan.sourceKey) ?: return false
        if (leases[source.zone]?.let { it.owner == bot.username.orEmpty() && it.plan == plan.identity && it.until > now } != true)
            return false
        val opponent = bot.combat.lastCombatWith
        val defendingAgainstGuard = source.zone == SubZone.ICE_QUEEN_LAIR && opponent is Npc &&
            opponent.id == ICE_QUEEN_GUARD && opponent.basePosition in source.zone.area
        // The combat timer outlives an NPC's last-opponent reference and its delayed drop callback.
        val fightingOtherOpponent = bot.combat.inCombat() && opponent != null && !defendingAgainstGuard &&
            (opponent !is Npc || opponent.id !in source.npcIds)
        if (!plan.mayContinue(now) || !bot.isAlive || bot.healthPercent < 35.0 || fightingOtherOpponent ||
            source.zone.entryBlocker(bot) != null ||
            CombatCoordinator.combatReadiness(bot, BotGearPurpose.MELEE) < source.minimumReadiness ||
            source.monster?.let { bot.slayer.level < it.level } == true) return false
        if (!plan.personal) {
            if (bot.equipment.filterNotNull().any { it.isDynamic ||
                    game.item.degradable.DegradableEquipmentHandler.getDegradable(it.id) != null ||
                    it.id in setOf(2550, 2570) }) return false
            return NativeOutputDemand.depth(bot, source.itemId, now, plan.identity).any {
                it.quantity > 0 && it.unitPrice >= plan.minimumBid
            }
        }
        if (source.itemId == EquipmentDropSources.ICE_GLOVES) return plan.startingStock == 0
        if (source.itemId == EquipmentDropSources.ANCIENT_STAFF) {
            return plan.startingStock == 0 && ancientStaffEligible(bot)
        }
        return source.itemId in BotTradeIntentions.generatedEquipmentAspirations(bot) ||
            BotTradeIntentions.hasUnmetPersonalSupplyDemand(bot, source.itemId) || bot.totalItemAmount(source.itemId) >= plan.stockTarget
    }

    fun creditedKill(bot: Bot, npc: Npc) { active[bot]?.creditedEquipmentKill(npc) }

    fun death(bot: Bot) {
        val script = active[bot] ?: return
        val plan = script.equipmentPlan ?: return
        plan.end()
        script.stopEquipmentCombat()
        release(bot, plan)
        script.stop()
    }

    private fun expire(now: Long) {
        for ((bot, script) in active.toMap()) {
            val plan = script.equipmentPlan ?: continue
            if (plan.deadline <= now) {
                plan.end()
                script.stopEquipmentCombat()
                release(bot, plan)
                script.stop()
            }
        }
        leases.entries.removeIf { it.value.until <= now }
    }
}
