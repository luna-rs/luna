package engine.bot.coordinator.skill

import api.bot.action.trading.NativeOutputDemand
import api.bot.script.BotScript
import api.bot.script.ProductionMode
import api.bot.script.ProductionPlan
import api.bot.script.VoidBotScript
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.predef.*
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.skills.CraftRuneBotScript
import game.bot.scripts.skills.CraftRuneBotScript.Companion.PURE_ESSENCE
import game.bot.scripts.skills.CraftRuneBotScript.Companion.RUNE_ESSENCE
import game.player.item.consume.food.Food
import game.skill.runecrafting.craftRune.CraftableRune
import game.skill.runecrafting.enterAltar.Altar
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Chooses a Runecrafting trip using owned materials or executable supply and a viable altar entrance.
 *
 * @author lare96
 */
object RunecraftingScriptFactory : SkillingScriptFactory(SKILL_RUNECRAFTING) {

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
        val funded = if (training) null else BotProductionPlanner.demandAwareFire(bot, level, duration)
        return (funded ?: choose(bot, level, training, duration))?.also {
            zones.clear()
            zones.add(it.altar.zone)
        } ?: VoidBotScript(bot)
    }

    internal fun getProductionScript(bot: Bot, mode: ProductionMode, duration: Duration,
                                     deficits: Map<Int, Int>): CraftRuneBotScript? {
        val sessionDuration = duration * SESSION_DURATION_MULTIPLIER
        val level = bot.runecrafting.staticLevel
        if (mode == ProductionMode.PROFIT)
            BotProductionPlanner.demandAwareFire(bot, level, sessionDuration)?.let { return it }
        return choose(bot, level, false, sessionDuration, mode = mode, deficits = deficits)
    }

    internal fun getAimScript(bot: Bot, duration: Duration, stock: BotProductionPlanner.AimStock): CraftRuneBotScript? =
        choose(bot, bot.runecrafting.staticLevel, true, duration, aimStock = stock)

    internal fun alternative(bot: Bot, plan: ProductionPlan, duration: Duration,
                             altarUnavailable: Boolean): CraftRuneBotScript? =
        choose(bot, bot.runecrafting.staticLevel, plan.training, duration, plan, altarUnavailable,
            mode = plan.mode, deficits = if (plan.mode == ProductionMode.PRODUCTION)
                ProductionCoordinator.outputDeficits(bot) else emptyMap())

    private fun choose(bot: Bot, level: Int, training: Boolean, duration: Duration,
                       previous: ProductionPlan? = null, altarUnavailable: Boolean = false,
                       mode: ProductionMode? = null, deficits: Map<Int, Int> = emptyMap(),
                       aimStock: BotProductionPlanner.AimStock? = null): CraftRuneBotScript? {
        val production = mode == ProductionMode.PRODUCTION
        val currentLevel = minOf(level, bot.runecrafting.level)
        val supply = HashMap<Int, BotProductionPlanner.RuneSupply?>()
        val canSell = !training && !production && previous == null
        val funded = HashMap<Int, List<NativeOutputDemand.Depth>>()
        fun source(id: Int): BotProductionPlanner.RuneSupply? {
            if (!supply.containsKey(id)) supply[id] = BotProductionPlanner.runeSupply(bot, id)
            return supply[id]
        }
        fun owned(id: Int): Boolean =
            bot.itemTracker.contains(id) || itemDef(id).notedId.orElse(-1).let { it >= 0 && bot.itemTracker.contains(it) }
        val canUseAbyss = previous == null && bot.recentEscape?.avoids(SubZone.ABYSS_ENTRY_MAGE) != true &&
            bot.health >= 30 && Food.values().any { it.heal >= 8 && bot.itemTracker.count(it.id) >= 4 }
        val candidates = buildList {
            for (rune in CraftableRune.entries) {
                if (production && rune.id !in deficits) continue
                if (rune.level > currentLevel || bot.recentEscape?.avoids(rune.altar.zone) == true) continue
                val talisman = rune.altar.talisman
                val hasAccess = owned(talisman)
                if (aimStock == BotProductionPlanner.AimStock.OWNED && !hasAccess) continue
                if (!hasAccess && source(talisman) == null) continue
                val needsAbyss = rune.altar == Altar.DEATH
                if (needsAbyss && !canUseAbyss) continue
                for (essence in listOf(RUNE_ESSENCE, PURE_ESSENCE)) {
                    if (essence == RUNE_ESSENCE && rune.level > 20) continue
                    if (rune.id in previous?.recipe?.products.orEmpty() &&
                        (altarUnavailable || essence in previous?.recipe?.materials.orEmpty())) continue
                    val onHand = owned(essence)
                    if (aimStock == BotProductionPlanner.AimStock.OWNED && !onHand) continue
                    val offered = if (onHand) null else source(essence) ?: continue
                    val yield = rune.outputMultiplier(currentLevel)
                    val cost = offered?.unitPrice ?: if (training) 0L else bot.world.economy.getPrice(essence)
                    val score = when (mode) {
                        ProductionMode.PRODUCTION -> deficits.getValue(rune.id).toDouble()
                        ProductionMode.PROFIT -> maxOf(1.0, bot.world.economy.getPrice(rune.id).toDouble() * yield - cost)
                        null -> if (training) rune.exp else bot.world.economy.getPrice(rune.id).toDouble() * yield - cost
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
            val viaAbyss = canUseAbyss && (rune.altar == Altar.DEATH ||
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
        val preferred = (if (production) ordinary.firstOrNull() else selectRankedActivity(bot, ordinary.takeWhile {
            it.owned == ordinary.first().owned && it.access == ordinary.first().access
        }.distinctBy { it.rune })) ?: return null
        for (candidate in (listOf(preferred) + ordinary.filter { it != preferred }).take(MAX_PLANS)) {
            val plan = BotProductionPlanner.select(bot, skillId, currentLevel, training, duration, candidate.key,
                maximumCoinsLimit = previous?.remainingCoins ?: Long.MAX_VALUE,
                deadlineLimit = previous?.deadline ?: Long.MAX_VALUE, mode = mode, outputDeficits = deficits,
                aimStock = aimStock)?.productionPlan
                ?: continue
            return script(candidate, plan)
        }
        return null
    }
}
