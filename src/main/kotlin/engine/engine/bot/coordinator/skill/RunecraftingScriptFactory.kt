package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import api.bot.action.trading.NativeOutputDemand
import api.bot.script.BotScript
import api.bot.script.ProfitGatheringGoal
import engine.bot.economy.BotProductionMetrics
import engine.bot.economy.BotProductionMetrics.RunecraftingStage
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTrainingSupplies
import api.bot.script.BotScript.ActionSafety
import api.bot.script.InventoryBotScript
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.VoidBotScript
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.totalItemAmount
import engine.bot.coordinator.skill.SkillingCoordinator.Companion.profitMode
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.controllers.Controllers.inWilderness
import game.bot.scripts.skills.CraftRuneBotScript
import game.bot.scripts.skills.MineBotScript
import game.skill.mining.Pickaxe
import io.luna.game.model.item.Item
import game.bot.scripts.skills.CraftRuneBotScript.Companion.PURE_ESSENCE
import game.bot.scripts.skills.CraftRuneBotScript.Companion.RUNE_ESSENCE
import game.player.item.consume.food.Food
import game.skill.runecrafting.craftRune.CraftableRune
import game.skill.runecrafting.enterAltar.Altar
import game.skill.runecrafting.equipTiara.Tiara
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.hours

/**
 * Chooses a Runecrafting trip using owned materials or executable supply and a viable altar entrance.
 *
 * @author lare96
 */
object RunecraftingScriptFactory : SkillingScriptFactory(SKILL_RUNECRAFTING) {

    internal val highProfitRunes = setOf(CraftableRune.NATURE, CraftableRune.LAW, CraftableRune.CHAOS, CraftableRune.DEATH)

    private const val MAX_PLANS = 4
    private const val SESSION_DURATION_MULTIPLIER = 2

    /**
     * One compatible essence and altar combination.
     *
     * @author lare96
     */
    private data class Candidate(val rune: CraftableRune, val essence: Int, val owned: Boolean,
                                 val access: Boolean, val score: Double, val purchasePrice: Long,
                                 val fundedScore: Double) {
        val key get() = recipeKey(rune, essence)
    }

    internal fun recipeKey(rune: CraftableRune, essence: Int): String =
        if (rune.level <= 20 && essence == PURE_ESSENCE) "runecraft:pure:${rune.name}" else "runecraft:${rune.name}"

    override fun getTrainingScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        createScript(bot, level, zones, training = true)

    override fun getProfitScript(bot: Bot, level: Int, zones: MutableList<SubZone>): BotScript =
        createScript(bot, level, zones, training = false)

    private fun createScript(bot: Bot, level: Int, zones: MutableList<SubZone>, training: Boolean): BotScript {
        val sampledDuration = getDuration(bot, skillId)
        val baseDuration = if (training) (sampledDuration + 20.minutes).coerceAtMost(120.minutes) else sampledDuration
        val duration = baseDuration * SESSION_DURATION_MULTIPLIER
        val funded = if (training) null else BotProductionPlanner.fundedRune(bot, level, duration, CraftableRune.FIRE)
        return (funded ?: choose(bot, level, training, duration))?.also {
            zones.clear()
            zones.add(it.altar.zone)
        } ?: essenceRestock(bot, level, duration, training)?.also {
            zones.clear()
            zones.add(SubZone.ESSENCE_MINE)
        } ?: VoidBotScript(bot)
    }

    /**
     * Offers high-level rune work as a stand-alone profit activity.
     */
    internal fun highRuneProfitScript(bot: Bot, duration: Duration): CraftRuneBotScript? {
        if (bot.runecrafting.level < CraftableRune.CHAOS.level || bot.inWilderness() ||
            !ActionSafety.NON_COMBAT.allows(bot) ||
            !BotCombatActionHandler.mayGainExperience(bot, skillId)) return null
        val level = bot.runecrafting.staticLevel
        val sessionDuration = duration * SESSION_DURATION_MULTIPLIER
        return (fundedHighRune(bot, level, sessionDuration) ?: choose(bot, level, false, sessionDuration,
            mode = ProductionMode.PROFIT, highRunesOnly = true))?.also { bot.profitMode = true }
    }

    private fun fundedHighRune(bot: Bot, level: Int, duration: Duration): CraftRuneBotScript? =
        highProfitRunes.shuffled().firstNotNullOfOrNull { BotProductionPlanner.fundedRune(bot, level, duration, it) }

    internal fun supportsFundedRune(rune: CraftableRune): Boolean =
        rune == CraftableRune.FIRE || rune in highProfitRunes

    internal fun altarTools(rune: CraftableRune): Set<Int> =
        if (rune.altar == Altar.DEATH) emptySet() else setOf(rune.altar.talisman)

    internal fun canUseAbyss(bot: Bot): Boolean =
        bot.recentEscape?.avoids(SubZone.ABYSS_ENTRY_MAGE) != true && bot.health >= 30 &&
            Food.values().any { it.heal >= 8 && bot.itemTracker.count(it.id) >= 4 }

    internal fun getProductionScript(bot: Bot, mode: ProductionMode, duration: Duration,
                                     deficits: Map<Int, Int>): BotScript? {
        val sessionDuration = duration * SESSION_DURATION_MULTIPLIER
        val level = bot.runecrafting.staticLevel
        if (mode == ProductionMode.PROFIT) {
            fundedHighRune(bot, level, sessionDuration)?.let { return it }
            BotProductionPlanner.fundedRune(bot, level, sessionDuration, CraftableRune.FIRE)?.let { return it }
        }
        return choose(bot, level, false, sessionDuration, mode = mode, deficits = deficits)
            ?: essenceRestock(bot, level, sessionDuration, false, mode, deficits)
    }

    /**
     * The recipe key prefix shared by every tiara binding recipe in [ProductionCatalogue].
     */
    internal const val BIND_TIARA_KEY = "bind-tiara:"

    /**
     * Plans a tiara binding session when production deficits include a tiara, such as one the bot wants.
     */
    internal fun getBindTiaraScript(bot: Bot, mode: ProductionMode, duration: Duration,
                                    deficits: Map<Int, Int>): InventoryBotScript? {
        val orders = tiaraOrders(bot)
        if (mode == ProductionMode.PRODUCTION) {
            val personal = deficits.filterKeys { id -> Tiara.BOT_BINDABLE_ALTARS.any { it.tiara == id } }
                .toMutableMap()
            for ((altar, _) in orders) {
                if (ProductionCoordinator.stockAmount(bot, altar.tiara) == 0L) personal.putIfAbsent(altar.tiara, 1)
            }
            if (personal.isNotEmpty()) {
                BotProductionPlanner.select(bot, skillId, bot.runecrafting.staticLevel, training = false,
                    duration = duration, keyPrefix = BIND_TIARA_KEY, mode = mode, outputDeficits = personal)
                    ?.let { return it }
            }
        }
        return planFundedTiara(bot, duration, orders)
    }

    /**
     * Quotes surplus only after the bot owns its working tiara. The planner reserves the funded output.
     */
    internal fun fundedTiaraScript(bot: Bot, duration: Duration, altar: Altar, maximumCoins: Long,
                                  deadline: Long): InventoryBotScript? =
        planFundedTiara(bot, duration, tiaraOrders(bot, altar), maximumCoins, deadline)

    private fun planFundedTiara(bot: Bot, duration: Duration, orders: List<Pair<Altar, Int>>,
                                maximumCoins: Long = Long.MAX_VALUE, deadline: Long = Long.MAX_VALUE): InventoryBotScript? =
        orders.asSequence()
            .filter { (altar, _) -> bot.totalItemAmount(altar.tiara) > 0 }
            .take(MAX_PLANS)
            .firstNotNullOfOrNull { (altar, _) ->
                BotProductionPlanner.select(bot, skillId, bot.runecrafting.staticLevel, training = false,
                    duration = duration, keyPrefix = "${BIND_TIARA_KEY}${altar.name}", merchantOutput = altar.tiara, directOnly = true,
                    maximumCoinsLimit = maximumCoins, deadlineLimit = deadline, mode = ProductionMode.PROFIT)
            }

    /**
     * Checks that another binding still has a buyer after accounting for the bot's existing surplus.
     */
    internal fun canBindForOrder(bot: Bot, plan: ProductionPlan): Boolean {
        val guard = plan.saleGuard ?: return true
        val owned = bot.totalItemAmount(guard.itemId)
        return owned > 0 && NativeOutputDemand.depth(bot, guard.itemId, excluding = guard.identity).any {
            it.quantity > owned - 1 && it.unitPrice.toLong() >= guard.minimumPrice
        }
    }

    private fun tiaraOrders(bot: Bot, onlyAltar: Altar? = null): List<Pair<Altar, Int>> =
        Tiara.BOT_BINDABLE_ALTARS.mapNotNull { altar ->
            if (onlyAltar != null && altar != onlyAltar || bot.recentEscape?.avoids(altar.zone) == true)
                return@mapNotNull null
            val level = CraftableRune.ALTAR_TO_RUNE.getValue(altar).level
            if (minOf(bot.runecrafting.level, bot.runecrafting.staticLevel) < level) return@mapNotNull null
            val surplus = (bot.totalItemAmount(altar.tiara) - 1).coerceAtLeast(0)
            val missing = ProductionCoordinator.orderedQuantity(bot, altar.tiara) - surplus
            if (missing > 0) altar to missing else null
        }.sortedByDescending { it.second }

    internal fun getAimScript(bot: Bot, duration: Duration, stock: BotProductionPlanner.AimStock): CraftRuneBotScript? =
        choose(bot, bot.runecrafting.staticLevel, true, duration, aimStock = stock)

    internal fun alternative(bot: Bot, plan: ProductionPlan, duration: Duration,
                             altarUnavailable: Boolean): CraftRuneBotScript? =
        choose(bot, bot.runecrafting.staticLevel, plan.training, duration, plan, altarUnavailable,
            mode = plan.mode, deficits = if (plan.mode == ProductionMode.PRODUCTION)
                ProductionCoordinator.outputDeficits(bot) else emptyMap())

    /**
     * Sizes one crafting session to repeated altar loads, then mines a four-session stock target.
     * The existing personal gathering goal counts only actual native output and preserves partial stock.
     */
    internal fun sessionEssence(duration: Duration): Int =
        (duration.inWholeMilliseconds / 180_000L * 27L).coerceIn(100L, 1_000L).toInt()

    internal fun essenceRestock(bot: Bot, level: Int, duration: Duration, training: Boolean,
                                mode: ProductionMode? = null, deficits: Map<Int, Int> = emptyMap(),
                                preferredRune: CraftableRune? = null, aimErrand: Boolean = false): MineBotScript? {
        if (duration <= Duration.ZERO || !ActionSafety.NON_COMBAT.allows(bot) || bot.inWilderness() ||
            !BotCombatActionHandler.mayGainExperience(bot, skillId) ||
            training && !BotCombatActionHandler.wantsToTrain(bot, skillId)) return null
        val essence = if (bot.mining.level >= 30) PURE_ESSENCE else RUNE_ESSENCE
        if (!ProductionGathering.canGather(bot, essence)) return null
        val current = minOf(level, bot.runecrafting.level, bot.runecrafting.staticLevel)
        val rune = CraftableRune.entries.asSequence().filter {
            it.level <= current && (essence == PURE_ESSENCE || it.level <= 20) &&
                (mode != ProductionMode.PRODUCTION || it.id in deficits) &&
                (preferredRune == null || preferredRune == it) &&
                bot.recentEscape?.avoids(it.altar.zone) != true &&
                (it.altar == Altar.DEATH && canUseAbyss(bot) ||
                    it.altar != Altar.DEATH && (bot.itemTracker.contains(it.altar.talisman) ||
                        bot.itemTracker.contains(it.altar.tiara))) &&
                (training || mode == ProductionMode.PRODUCTION ||
                    CraftRuneBotScript.profitable(bot, it, essence))
        }.maxByOrNull { if (mode == ProductionMode.PRODUCTION) deficits.getValue(it.id).toDouble()
            else if (training) it.exp else bot.world.economy.getPrice(it.id).toDouble() * it.outputMultiplier(current) }
            ?: return null
        val target = 4 * sessionEssence(if (aimErrand) maxOf(duration, 60.minutes) else duration)
        if (ProfitGatheringGoal.physical(bot, essence) >= target) return null
        val pickaxe = Pickaxe.entries.filter { it.level <= bot.mining.level &&
            ProfitGatheringGoal.physical(bot, it.id) > 0L }.minByOrNull { it.speed } ?: return null
        val missing = target - ProfitGatheringGoal.physical(bot, essence)
        val estimated = (missing * pickaxe.speed * 900L).milliseconds + 10.minutes
        val miningTime = if (aimErrand) duration else maxOf(90.minutes, estimated).coerceAtMost(6.hours)
        val script = ProductionGathering.forAim(bot, essence, target, miningTime) as? MineBotScript ?: return null
        BotTradeIntentions.recordStockTarget(bot, essence, target)
        if (training) BotTrainingSupplies.remember(bot, skillId, listOf(Item(essence, target / 4)))
        if (!aimErrand) script.resumeRunecrafting(rune, duration, training, mode, essence, target)
        BotProductionMetrics.recordRunecrafting(RunecraftingStage.RESTOCK_STARTED)
        return script
    }

    /**
     * Resumes only native crafting after a personal essence outing, never recursively opening another mining trip.
     */
    internal fun resumeEssence(bot: Bot, rune: CraftableRune, duration: Duration, training: Boolean,
                               mode: ProductionMode?): CraftRuneBotScript? {
        val deficits = if (mode == ProductionMode.PRODUCTION) ProductionCoordinator.outputDeficits(bot) else emptyMap()
        if (duration <= Duration.ZERO || !ActionSafety.NON_COMBAT.allows(bot) || bot.inWilderness() ||
            !BotCombatActionHandler.mayGainExperience(bot, skillId) ||
            training && !BotCombatActionHandler.wantsToTrain(bot, skillId)) {
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.RESTOCK_UNSAFE)
            return null
        }
        val trip = choose(bot, bot.runecrafting.staticLevel, training, duration, mode = mode, deficits = deficits,
            aimStock = BotProductionPlanner.AimStock.OWNED, preferredRune = rune) ?: return null
        BotProductionMetrics.recordRunecrafting(if (trip.altar == rune.altar) RunecraftingStage.ORIGINAL_ALTAR
            else RunecraftingStage.FALLBACK_ALTAR)
        trip.trainingGoal = skillId.takeIf { training }
        return trip
    }

    private fun choose(bot: Bot, level: Int, training: Boolean, duration: Duration,
                       previous: ProductionPlan? = null, altarUnavailable: Boolean = false,
                       mode: ProductionMode? = null, deficits: Map<Int, Int> = emptyMap(),
                       aimStock: BotProductionPlanner.AimStock? = null,
                       highRunesOnly: Boolean = false, preferredRune: CraftableRune? = null): CraftRuneBotScript? {
        val production = mode == ProductionMode.PRODUCTION
        val currentLevel = minOf(level, bot.runecrafting.level)
        val supply = HashMap<Int, BotProductionPlanner.RuneSupply?>()
        val canSell = aimStock != BotProductionPlanner.AimStock.OWNED && !training && !production && previous == null
        val funded = HashMap<Int, List<NativeOutputDemand.Depth>>()
        fun source(id: Int): BotProductionPlanner.RuneSupply? {
            if (!supply.containsKey(id)) supply[id] = BotProductionPlanner.runeSupply(bot, id)
            return supply[id]
        }
        fun owned(id: Int): Boolean =
            bot.itemTracker.contains(id) || itemDef(id).notedId.orElse(-1).let { it >= 0 && bot.itemTracker.contains(it) }
        val abyssAvailable by lazy { previous == null && canUseAbyss(bot) }
        val candidates = buildList {
            for (rune in CraftableRune.entries) {
                if (production && rune.id !in deficits) continue
                if (rune.level > currentLevel || bot.recentEscape?.avoids(rune.altar.zone) == true) continue
                if (highRunesOnly && rune !in highProfitRunes) continue
                val needsAbyss = rune.altar == Altar.DEATH
                if (needsAbyss && !abyssAvailable) continue
                val talisman = rune.altar.talisman
                val hasAccess = needsAbyss || owned(talisman) || bot.itemTracker.contains(rune.altar.tiara)
                if (aimStock == BotProductionPlanner.AimStock.OWNED && !hasAccess) continue
                if (!hasAccess && source(talisman) == null) continue
                for (essence in listOf(RUNE_ESSENCE, PURE_ESSENCE)) {
                    if (essence == RUNE_ESSENCE && rune.level > 20) continue
                    if (rune.id in previous?.recipe?.products.orEmpty() &&
                        (altarUnavailable || essence in previous?.recipe?.materials.orEmpty())) continue
                    val onHand = owned(essence)
                    if (aimStock == BotProductionPlanner.AimStock.OWNED && !onHand) continue
                    val offered = if (onHand) null else source(essence) ?: continue
                    val yield = rune.outputMultiplier(currentLevel)
                    val cost = offered?.unitPrice ?: if (training) 0L else bot.world.economy.getPrice(essence)
                    val margin = bot.world.economy.getPrice(rune.id).toDouble() * yield - cost
                    val score = when (mode) {
                        ProductionMode.PRODUCTION -> deficits.getValue(rune.id).toDouble()
                        ProductionMode.PROFIT -> if (rune in highProfitRunes) margin else maxOf(1.0, margin)
                        null -> if (training) rune.exp else margin
                    }
                    val fundedScore = if (canSell) {
                        val marketCost = offered?.unitPrice ?: source(essence)?.unitPrice ?: cost
                        funded.getOrPut(rune.id) { NativeOutputDemand.depth(bot, rune.id) }
                            .asSequence().filter { it.quantity >= yield }
                            .maxOfOrNull { it.unitPrice.toDouble() * yield - marketCost } ?: 0.0
                    } else 0.0
                    if (score > 0.0 || fundedScore > 0.0)
                        add(Candidate(rune, essence, onHand, hasAccess, score, offered?.unitPrice ?: 0L, fundedScore))
                }
            }
        }.sortedWith(compareByDescending<Candidate> { it.owned }.thenByDescending { it.access }
            .thenByDescending { it.score }.thenBy { it.purchasePrice }.thenByDescending { it.rune.level })
        fun script(candidate: Candidate, plan: ProductionPlan): CraftRuneBotScript {
            val rune = candidate.rune
            val viaAbyss = abyssAvailable && (rune.altar == Altar.DEATH ||
                rand(0.25 + bot.personality.confidence.coerceIn(0.0, 1.0) * 0.5))
            return CraftRuneBotScript(bot, rune.altar, duration, viaAbyss, profit = !training && !production).also {
                it.planProduction(plan)
            }
        }

        val selling = candidates.filter { it.fundedScore > 0.0 }
            .sortedWith(compareByDescending<Candidate> { it.owned }.thenByDescending { it.access }
                .thenByDescending { it.fundedScore }.thenBy { it.purchasePrice })
        val preferredSale = selectRankedActivity(bot, selling.takeWhile {
            it.owned == selling.first().owned && it.access == selling.first().access
        }.distinctBy { it.rune })
        for (candidate in (listOfNotNull(preferredSale) + selling.filter { it != preferredSale }).take(MAX_PLANS)) {
            val plan = BotProductionPlanner.select(bot, skillId, currentLevel, false, duration,
                candidate.key, merchantOutput = candidate.rune.id, directOnly = true, mode = mode)?.productionPlan ?: continue
            return script(candidate, plan)
        }

        val ordinary = candidates.filter { it.score > 0.0 }
        // Try both owned essence tiers at the planned altar before spending any attempts on another route.
        if (preferredRune != null && ordinary.isEmpty()) {
            BotProductionMetrics.recordRunecrafting(RunecraftingStage.NO_OWNED_ROUTE)
            return null
        }
        val preferred = (if (preferredRune != null || production) ordinary.firstOrNull() else selectRankedActivity(bot, ordinary.takeWhile {
            it.owned == ordinary.first().owned && it.access == ordinary.first().access
        }.distinctBy { it.rune })) ?: return null
        val ranked = if (preferredRune != null) ordinary.sortedByDescending { it.rune == preferredRune }
                     else listOf(preferred) + ordinary.filter { it != preferred }
        for (candidate in ranked.take(MAX_PLANS)) {
            val plan = BotProductionPlanner.select(bot, skillId, currentLevel, training, duration, candidate.key,
                maximumCoinsLimit = previous?.remainingCoins ?: Long.MAX_VALUE,
                deadlineLimit = previous?.deadline ?: Long.MAX_VALUE, mode = mode, outputDeficits = deficits,
                aimStock = aimStock)?.productionPlan
                ?: continue
            return script(candidate, plan)
        }
        if (preferredRune != null) BotProductionMetrics.recordRunecrafting(RunecraftingStage.OWNED_PLAN_FAILED)
        return null
    }
}
