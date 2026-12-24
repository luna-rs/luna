package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import api.bot.action.BotSupplySources
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotTradeManager
import api.bot.action.trading.BotTradePurpose
import api.bot.script.BotScript
import api.bot.script.ProductionRecipe
import api.bot.script.ProfitGatheringGoal
import api.bot.script.VoidBotScript
import api.bot.script.ZonedBotScript
import api.predef.SKILL_AGILITY
import api.predef.SKILL_FARMING
import api.predef.SKILL_FIREMAKING
import api.predef.SKILL_FISHING
import api.predef.SKILL_HERBLORE
import api.predef.herblore
import api.predef.SKILL_MINING
import api.predef.SKILL_RUNECRAFTING
import api.predef.SKILL_SMITHING
import api.predef.SKILL_SLAYER
import api.predef.SKILL_THIEVING
import api.predef.SKILL_WOODCUTTING
import engine.bot.coordinator.skill.BotProductionPlanner.AimStock
import game.bot.scripts.skills.AgilityBotCourse
import game.bot.scripts.skills.AgilityBotScript
import game.bot.scripts.skills.SlayerBotScript
import game.bot.scripts.DruidicRitualBotScript
import game.skill.fishing.catchFish.Tool
import game.skill.mining.Pickaxe
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Selects bounded native work and supply visits for one aim's skill.
 *
 * @author lare96
 */
object BotAimJobs {
    private const val READINESS_QUOTES = 12

    /**
     * A native supply visit and the inputs whose physical gains count as progress.
     *
     * @author lare96
     */
    data class Supply(val script: BotScript, val items: Set<Int>)

    /**
     * Prefers stocked work. A real, affordable source or a native gathering trip makes a weaker candidate.
     */
    fun readiness(bot: Bot, skill: Int, mayRestock: Boolean): Double {
        if (!BotCombatActionHandler.wantsToTrain(bot, skill)) return 0.0
        if (skill == SKILL_FARMING) return FarmingScriptFactory.aimReadiness(bot, mayRestock)
        if (!productionAim(skill)) return ordinaryReadiness(bot, skill)

        val recipes = recipes(bot, skill).toList()
        val stock = HashMap<Int, Long>()
        fun carried(id: Int): Long = stock.getOrPut(id) { unnoted(bot, id) }
        if (recipes.any { recipe ->
                recipe.coinCost <= carried(995) && recipe.tools.all { carried(it) > 0L } &&
                    recipe.materials.all { (id, amount) -> carried(id) >= amount }
            }) return 1.0
        if (skill == SKILL_HERBLORE && HerbloreScriptFactory.shouldUseDruidicFallback(bot, bot.herblore.staticLevel)) return 0.65
        if (!mayRestock) return 0.0

        val sources = ProductionTrainingSupplies(bot)
        val quotes = HashMap<Int, BotSupplySources.VisitQuote?>()
        val gathering = HashMap<Int, Boolean>()
        val purse = purchaseBudget(bot)
        for (recipe in recipes) {
            var available = purse - recipe.coinCost
            var gather = false
            var feasible = available >= 0L
            for ((id, amount) in requirements(recipe)) {
                val missing = amount - ProfitGatheringGoal.physical(bot, id)
                if (missing <= 0) continue
                if (id in recipe.materials && gathering.getOrPut(id) { ProductionGathering.canGather(bot, id) }) {
                    gather = true
                    continue
                }
                val quote = quotes[id] ?: if (id in quotes || quotes.size >= READINESS_QUOTES || available < 1L) null
                    else sources.firstSource(id).also { quotes[id] = it }
                val cost = quote?.takeIf { it.quantity >= missing }?.unitPrice
                if (cost == null || cost > available / missing) {
                    feasible = false
                    break
                }
                available -= cost * missing
            }
            if (feasible) return if (gather) 0.45 else 0.55
        }
        return 0.0
    }

    /**
     * A Farming aim with pending growth can yield to ordinary play while the native scheduler waits.
     */
    fun waitingForHarvest(bot: Bot, skill: Int, mayRestock: Boolean): Boolean =
        skill == SKILL_FARMING && FarmingScriptFactory.aimWaitingForHarvest(bot, mayRestock)

    /**
     * Starts the aim's native training method. Production draws ingredients already in inventory or the bank.
     */
    fun work(bot: Bot, skill: Int, duration: Duration): BotScript? {
        if (duration <= Duration.ZERO || !BotCombatActionHandler.wantsToTrain(bot, skill)) return null
        val level = minOf(bot.skill(skill).staticLevel, bot.skill(skill).level)
        val script = when {
            skill == SKILL_FARMING -> FarmingScriptFactory.aimVisit(bot, duration, acquire = false)
            skill == SKILL_RUNECRAFTING -> RunecraftingScriptFactory.getAimScript(bot, duration, AimStock.OWNED)
            skill == SKILL_SMITHING -> BotProductionPlanner.selectSmithing(bot, level, true, duration,
                allowBlastFurnace = true, aimStock = AimStock.OWNED)
            productionAim(skill) -> BotProductionPlanner.select(bot, skill, level, true, duration,
                aimStock = AimStock.OWNED) ?: if (skill == SKILL_HERBLORE && HerbloreScriptFactory.shouldUseDruidicFallback(bot, level)) DruidicRitualBotScript(bot) else null
            skill == SKILL_SLAYER -> SlayerBotScript(bot, duration).takeIf { ordinaryReadiness(bot, skill) > 0.0 }
            else -> SkillingCoordinator.factories[skill]?.getTrainingScript(bot, level, ArrayList())
        }
        return bounded(script, skill, duration)
    }

    /**
     * Uses the existing shopping, direct trade and gathering paths for the aim's next usable manufacturing attempt.
     */
    fun supply(bot: Bot, skill: Int, duration: Duration, essenceBudget: Duration): Supply? {
        if (duration <= Duration.ZERO || !BotCombatActionHandler.wantsToTrain(bot, skill)) return null
        if (skill == SKILL_FARMING) {
            val script = FarmingScriptFactory.aimVisit(bot, duration, acquire = true) ?: return null
            return Supply(bounded(script, skill, duration) ?: return null,
                script.preparationSupplies().mapTo(linkedSetOf()) { it.id })
        }
        if (!productionAim(skill)) return null

        val level = minOf(bot.skill(skill).staticLevel, bot.skill(skill).level)
        if (skill == SKILL_SMITHING) {
            val script = BotProductionPlanner.selectSmithing(bot, level, true, duration,
                allowBlastFurnace = true, aimStock = AimStock.ACQUIRE)
            if (script != null) {
                val observed = when (script) {
                    is game.bot.scripts.BlastFurnaceBotScript ->
                        game.content.blastFurnace.BlastFurnace.ingredients(script.selectedBar).mapTo(linkedSetOf()) { it.id } +
                            script.selectedBar.id
                    is api.bot.script.InventoryBotScript -> script.productionPlan?.targets()?.keys.orEmpty()
                    else -> emptySet()
                }
                return Supply(bounded(script, skill, duration) ?: return null, observed)
            }
        }
        val purchase = if (skill == SKILL_RUNECRAFTING)
            RunecraftingScriptFactory.getAimScript(bot, duration, AimStock.ACQUIRE)
        else BotProductionPlanner.select(bot, skill, level, true, duration, aimStock = AimStock.ACQUIRE)
        if (purchase != null) {
            val observed = purchase.productionPlan?.targets()?.keys.orEmpty()
            return Supply(bounded(purchase, skill, duration) ?: return null, observed)
        }

        if (skill == SKILL_RUNECRAFTING) {
            RunecraftingScriptFactory.essenceRestock(bot, level, essenceBudget, training = true, aimErrand = true)?.let {
                val item = it.profitGathering?.itemId ?: return null
                return Supply(bounded(it, skill, essenceBudget) ?: return null, setOf(item))
            }
        }
        val tried = hashSetOf<Int>()
        for (recipe in recipes(bot, skill)) {
            for ((id, amount) in recipe.materials) {
                if (unnoted(bot, id) >= amount || id in tried || !ProductionGathering.canGather(bot, id)) continue
                // A gathering trip is useful only when the remaining ingredients and tools are also attainable.
                if (!canCompleteBasket(bot, recipe, id)) continue
                tried += id
                val script = ProductionGathering.forAim(bot, id, amount, duration)
                if (script != null) return Supply(bounded(script, skill, duration) ?: return null, setOf(id))
                if (tried.size >= READINESS_QUOTES) return null
            }
        }
        return null
    }

    private fun ordinaryReadiness(bot: Bot, skill: Int): Double {
        val level = bot.skill(skill).level
        val tool = when (skill) {
            SKILL_MINING -> {
                if (Pickaxe.entries.any { it.level <= level && ProfitGatheringGoal.physical(bot, it.id) > 0L }) return 1.0
                Pickaxe.BRONZE.id
            }
            SKILL_WOODCUTTING -> {
                if (Axe.entries.any { it.level <= level && ProfitGatheringGoal.physical(bot, it.id) > 0L }) return 1.0
                Axe.BRONZE.id
            }
            SKILL_FISHING -> {
                if (ProfitGatheringGoal.physical(bot, Tool.SMALL_NET.id) > 0L) return 1.0
                Tool.SMALL_NET.id
            }
            SKILL_AGILITY -> return if (AgilityBotCourse.entries.any { AgilityBotScript.canTrain(bot, it) }) 1.0 else 0.0
            SKILL_THIEVING -> return 1.0
            SKILL_SLAYER -> return if (SlayerScriptFactory.hasLoadout(bot)) 1.0 else 0.0
            else -> return 0.0
        }
        val quote = BotSupplySources.reachableQuote(bot, tool, 1)
        return if (quote != null && quote.totalCoins <= purchaseBudget(bot)) 0.55 else 0.0
    }

    private fun recipes(bot: Bot, skill: Int): Sequence<ProductionRecipe> {
        val level = minOf(bot.skill(skill).staticLevel, bot.skill(skill).level)
        return ProductionCatalogue.bySkill[skill].orEmpty().asSequence()
            .filterNot { it.profitOnly }.mapNotNull { it.describe(bot) }
            .filter { it.level <= level && it.experience > 0.0 }
    }

    private fun requirements(recipe: ProductionRecipe): Map<Int, Int> =
        recipe.materials + recipe.tools.associateWith { 1 }

    private fun productionAim(skill: Int): Boolean =
        skill == SKILL_FIREMAKING || skill in ProductionCoordinator.productionSkills

    private fun canCompleteBasket(bot: Bot, recipe: ProductionRecipe, gathering: Int): Boolean {
        var remaining = purchaseBudget(bot) - recipe.coinCost
        if (remaining < 0) return false
        val sources = ProductionTrainingSupplies(bot)
        for ((id, amount) in requirements(recipe)) {
            val missing = amount - ProfitGatheringGoal.physical(bot, id)
            if (id == gathering || missing <= 0 ||
                id in recipe.materials && ProductionGathering.canGather(bot, id)) continue
            val quote = sources.firstSource(id)?.takeIf { it.quantity >= missing } ?: return false
            if (quote.unitPrice > remaining / missing) return false
            remaining -= missing * quote.unitPrice
        }
        return true
    }

    internal fun purchaseBudget(bot: Bot): Long = (BotTradeManager.transferableAmount(bot, 995).toDouble() *
        BotTradeIntentions.budgetFraction(bot, BotTradePurpose.BUY)).toLong()

    private fun unnoted(bot: Bot, item: Int): Long =
        bot.inventory.computeAmountForId(item).toLong() + bot.bank.computeAmountForId(item)

    private fun bounded(script: BotScript?, skill: Int, duration: Duration): BotScript? =
        script?.takeUnless { it is VoidBotScript }?.also {
            it.trainingGoal = skill
            (it as? ZonedBotScript)?.windDown(duration)
        }
}
