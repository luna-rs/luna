package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import api.bot.action.trading.GatheringLiquidity
import api.bot.script.BotScript
import api.bot.script.ProductionRecipe
import api.bot.zone.SubZone
import api.predef.runecrafting
import api.predef.ext.totalItemAmount
import game.skill.fishing.catchFish.Fish
import game.skill.runecrafting.essencePouch.EssencePouch
import game.skill.mining.Ore
import game.skill.woodcutting.cutTree.Tree
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Finds a native gathering trip for a missing input when a production or training planner cannot build its batch.
 *
 * @author lare96
 */
internal object ProductionGathering {
    private const val INPUTS_PER_DECISION = 8
    private val gatherers by lazy {
        buildMap {
            Ore.entries.filter { it.item > 0 && it != Ore.GEM_ROCK && it.sizes.isEmpty() }
                .forEach { put(it.item, MiningScriptFactory) }
            WoodcuttingScriptFactory.routes.keys.forEach { put(it.logId, WoodcuttingScriptFactory) }
            Fish.entries.forEach { put(it.id, FishingScriptFactory) }
        }
    }
    private val recipesBySkill by lazy {
        ProductionCatalogue.bySkill.mapValues { (_, entries) ->
            entries.filter { entry -> entry.inputs.any { it in gatherers } }
        }
    }

    fun forSkill(bot: Bot, skill: Int, level: Int, duration: Duration, zones: MutableList<SubZone> = ArrayList(),
                 wantedProducts: Set<Int>? = null): BotScript? {
        if (!GatheringLiquidity.available(bot) || duration <= Duration.ZERO ||
            !BotCombatActionHandler.mayGainExperience(bot, skill)) return null
        val current = minOf(level, bot.skill(skill).level)
        val entries = recipesBySkill[skill] ?: return null
        val recipes = entries.asSequence()
            .filter { wantedProducts == null || it.outputs.any(wantedProducts::contains) }
            .mapNotNull { it.describe(bot) }
            .filter { it.level <= current }
        return forRecipes(bot, recipes, duration, zones)
    }

    fun forRecipes(bot: Bot, recipes: Sequence<ProductionRecipe>, duration: Duration,
                   zones: MutableList<SubZone> = ArrayList()): BotScript? {
        if (!GatheringLiquidity.available(bot) || duration <= Duration.ZERO) return null
        val supplies = ProductionTrainingSupplies(bot)
        val tools = HashMap<Int, Boolean>()
        val considered = HashSet<Int>()
        val ownedOrDelivered = HashMap<Int, Long>()
        for (recipe in recipes) {
            for ((id, minimum) in recipe.materials) {
                val factory = gatherers[id] ?: continue
                if (id in considered || GatheringLiquidity.listingRoom(bot, id) == 0) continue
                val owned = ownedOrDelivered.getOrPut(id) {
                    val pouched = if (GatheringLiquidity.isEssence(id)) EssencePouch.entries.asSequence().filter {
                        it.level <= bot.runecrafting.staticLevel && it.isOwnedBy(bot) && bot.attributes()[it.essenceId] == id
                    }.sumOf { bot.attributes()[it.essence].toLong() } else 0L
                    bot.totalItemAmount(id).toLong() + pouched
                }
                if (owned >= minimum) continue
                if (recipe.tools.any { tool ->
                        !tools.getOrPut(tool) {
                            bot.totalItemAmount(tool) > 0 || supplies.firstSource(tool) != null
                        }
                    }) continue
                if (!considered.add(id)) continue
                val level = bot.skill(factory.skillId).staticLevel
                val opportunity = when (factory) {
                    MiningScriptFactory -> MiningScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
                    WoodcuttingScriptFactory -> WoodcuttingScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
                    FishingScriptFactory -> FishingScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
                    else -> null
                }
                if (opportunity != null) return opportunity.start(zones, duration)
                if (considered.size >= INPUTS_PER_DECISION) return null
            }
        }
        return null
    }
}
