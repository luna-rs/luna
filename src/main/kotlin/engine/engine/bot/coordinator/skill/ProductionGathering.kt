package engine.bot.coordinator.skill

import api.bot.action.BotCombatActionHandler
import api.bot.action.trading.GatheringLiquidity
import api.bot.script.BotScript
import api.bot.script.ProfitGatheringGoal
import api.bot.script.ProductionRecipe
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.predef.runecrafting
import api.predef.ext.totalItemAmount
import game.bot.scripts.skills.CutTreeBotScript
import game.bot.scripts.skills.MineBotScript
import game.skill.fishing.catchFish.Fish
import game.skill.runecrafting.essencePouch.EssencePouch
import game.skill.mining.Ore
import game.skill.mining.Pickaxe
import game.skill.smithing.BarType
import game.content.blastFurnace.BlastFurnace
import game.skill.woodcutting.cutTree.Axe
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

    /**
     * Checks a source's native prerequisites without starting a visit or promising stock.
     */
    fun canGather(bot: Bot, id: Int): Boolean {
        if (!GatheringLiquidity.available(bot)) return false
        val factory = gatherers[id] ?: return false
        if (!BotCombatActionHandler.mayGainExperience(bot, factory.skillId)) return false
        return when (factory) {
            MiningScriptFactory -> aimMine(bot, id) != null
            WoodcuttingScriptFactory -> aimTrees(bot, id) != null
            FishingScriptFactory -> FishingScriptFactory.canGather(bot, id, currentLevel(bot, factory.skillId))
            else -> false
        }
    }

    internal fun forAim(bot: Bot, id: Int, minimum: Int, duration: Duration): BotScript? {
        val factory = gatherers[id] ?: return null
        if (!GatheringLiquidity.available(bot) || duration <= Duration.ZERO ||
            !BotCombatActionHandler.mayGainExperience(bot, factory.skillId)) return null
        val script = when (factory) {
            MiningScriptFactory -> aimMine(bot, id)?.let { (ore, zones) ->
                MineBotScript(bot, setOf(ore), duration, zones.toMutableList(), setOf(ore))
            }
            WoodcuttingScriptFactory -> aimTrees(bot, id)?.let { (tree, zones) ->
                CutTreeBotScript(bot, setOf(tree), duration, zones.toMutableList())
            }
            FishingScriptFactory -> FishingScriptFactory.gatherAim(bot, id, currentLevel(bot, factory.skillId), duration)
            else -> null
        } ?: return null
        val target = maxOf(minimum, bot.inventory.capacity() - 4)
        script.profitGathering = ProfitGatheringGoal.aimRestock(bot, id, target, duration) ?: return null
        return script
    }

    private fun aimMine(bot: Bot, id: Int): Pair<Ore, List<SubZone>>? {
        val level = currentLevel(bot, MiningScriptFactory.skillId)
        if (Pickaxe.entries.none { it.level <= level && ProfitGatheringGoal.physical(bot, it.id) > 0L }) return null
        val ore = Ore.entries.firstOrNull { source ->
            source != Ore.PURE_ESSENCE && source.item > 0 &&
                (if (source == Ore.RUNE_ESSENCE && bot.skill(MiningScriptFactory.skillId).level >= Ore.PURE_ESSENCE.level)
                    Ore.PURE_ESSENCE else source).item == id
        } ?: return null
        val zones = MiningScriptFactory.activities(bot, level, false).asSequence()
            .filter { ore in it.tokens }.flatMap { it.zones.asSequence() }
            .filter { reachable(bot, it) }.toList()
        return if (zones.isEmpty()) null else ore to zones
    }

    private fun aimTrees(bot: Bot, id: Int): Pair<Tree, List<SubZone>>? {
        val level = currentLevel(bot, WoodcuttingScriptFactory.skillId)
        if (Axe.entries.none { it.level <= level && ProfitGatheringGoal.physical(bot, it.id) > 0L }) return null
        val tree = WoodcuttingScriptFactory.routes.keys.firstOrNull { it.logId == id && it.level <= level } ?: return null
        if ((tree == Tree.TEAK || tree == Tree.MAHOGANY) && !CutTreeBotScript.groveSuppliesOwned(bot)) return null
        val zones = WoodcuttingScriptFactory.routes.getValue(tree).filter { reachable(bot, it) }
        return if (zones.isEmpty()) null else tree to zones
    }

    private fun currentLevel(bot: Bot, skill: Int): Int = minOf(bot.skill(skill).staticLevel, bot.skill(skill).level)

    private fun reachable(bot: Bot, zone: SubZone): Boolean =
        zone.entryBlocker(bot) == null && bot.recentEscape?.avoids(zone) != true

    private fun opportunity(bot: Bot, id: Int): GatheringOpportunity? {
        val factory = gatherers[id] ?: return null
        val level = bot.skill(factory.skillId).staticLevel
        return when (factory) {
            MiningScriptFactory -> MiningScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
            WoodcuttingScriptFactory -> WoodcuttingScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
            FishingScriptFactory -> FishingScriptFactory.profitCandidate(bot, level, items = setOf(id), personal = true)
            else -> null
        }
    }

    fun forSkill(bot: Bot, skill: Int, level: Int, duration: Duration, zones: MutableList<SubZone> = ArrayList(),
                 wantedProducts: Set<Int>? = null): BotScript? {
        if (!GatheringLiquidity.available(bot) || duration <= Duration.ZERO ||
            !BotCombatActionHandler.mayGainExperience(bot, skill)) return null
        val current = minOf(level, bot.skill(skill).level)
        if (skill == api.predef.SKILL_SMITHING) {
            // Restock a complete bulk smelting recipe through the existing personal gathering goal.
            val bars = listOf(BarType.IRON, BarType.STEEL).filter {
                it.level <= current && (wantedProducts == null || it.id in wantedProducts)
            }.sortedByDescending { bar ->
                BlastFurnace.ingredients(bar).minOf { bot.totalItemAmount(it.id) / it.amount }
            }
            val target = (duration.inWholeMilliseconds / 4_000L).coerceIn(24L, 1_000L).toInt()
            for (bar in bars) {
                val recipe = BlastFurnace.ingredients(bar)
                val missing = recipe.filter { bot.totalItemAmount(it.id) < it.amount * target }
                if (missing.isEmpty() || missing.any { !canGather(bot, it.id) }) continue
                for (ingredient in missing) {
                    forAim(bot, ingredient.id, ingredient.amount * target, duration)?.let { return it }
                }
            }
        }
        val entries = recipesBySkill[skill] ?: return null
        val recipes = entries.asSequence()
            .filter { wantedProducts == null || it.outputs.any(wantedProducts::contains) }
            .mapNotNull { it.describe(bot) }
            .filter { it.level <= current }
        val ordered = if (skill == api.predef.SKILL_SMITHING) recipes.sortedWith(
            compareByDescending<ProductionRecipe> { recipe ->
                recipe.materials.any { (id, count) -> bot.totalItemAmount(id) >= count }
            }.thenByDescending { it.level }.thenByDescending { it.experience }) else recipes
        return forRecipes(bot, ordered, duration, zones)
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
                if (id !in gatherers) continue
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
                val opportunity = opportunity(bot, id)
                if (opportunity != null) return opportunity.start(zones, duration)
                if (considered.size >= INPUTS_PER_DECISION) return null
            }
        }
        return null
    }
}
