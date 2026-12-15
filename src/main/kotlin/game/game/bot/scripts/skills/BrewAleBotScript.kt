package game.bot.scripts.skills

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.isRealBot
import api.bot.script.BotScript
import api.bot.script.DynamicBotScript
import api.predef.SKILL_COOKING
import api.predef.cooking
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.skill.cooking.brewing.AleBrewing
import game.skill.cooking.brewing.BrewRecipe
import game.skill.cooking.brewing.Brewery
import game.skill.cooking.brewing.BrewingBatch
import game.skill.cooking.brewing.BrewingBatch.Companion.APPLE
import game.skill.cooking.brewing.BrewingBatch.Companion.APPLE_MUSH
import game.skill.cooking.brewing.BrewingBatch.Companion.BUCKET
import game.skill.cooking.brewing.BrewingBatch.Companion.GLASS
import game.skill.cooking.brewing.BrewingBatch.Companion.KEG
import game.skill.cooking.brewing.BrewingBatch.Companion.MALT
import game.skill.cooking.brewing.BrewingBatch.Companion.POT
import game.skill.cooking.brewing.BrewingBatch.Companion.WATER
import game.skill.cooking.brewing.BrewingBatch.Companion.YEAST
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Completes a brewery visit using native inventory and object interactions. The brewery save supplies the
 * continuation after fermentation, even when the bot logs out or switches activities.
 *
 * @author lare96
 */
class BrewAleBotScript private constructor(
    bot: Bot, private val site: Brewery, private val recipe: BrewRecipe?, private val supplies: List<Item>
) : DynamicBotScript(bot) {
    private val batch get() = AleBrewing.batch(bot, site)
    private fun valid() = !isPaused() && !isTerminated() && isActionSafe()

    companion object {
        private var Bot.brewingRetryAt by Attr.long().persist("bot_brewing_retry_at")

        @JvmStatic
        fun returnVisit(bot: Bot): BotScript? {
            if (!eligible(bot)) return null
            AleBrewing.update(bot)
            for (site in preferredSites(bot)) {
                val batch = AleBrewing.batch(bot, site)
                val brew = batch.barrel.recipe ?: batch.recipe
                val pints = when {
                    batch.barrel.waste -> 0
                    batch.barrel.pints > 0 -> batch.barrel.pints
                    !batch.ready -> continue
                    batch.result == BrewingBatch.Outcome.SPOILED -> 0
                    brew == BrewRecipe.KELDA_STOUT -> 1
                    else -> 8
                }
                val containers = containers(bot, brew, pints)
                if (pints == 0 || containers.isNotEmpty()) return BrewAleBotScript(bot, site, null, containers)
            }
            return null
        }

        internal fun startVisit(bot: Bot, level: Int): BotScript? {
            if (!eligible(bot)) return null
            val recipes = BrewRecipe.entries.filter {
                it != BrewRecipe.KELDA_STOUT && it.level <= minOf(level, bot.cooking.level)
            }.sortedByDescending { it.level }
            for (site in preferredSites(bot)) {
                val batch = AleBrewing.batch(bot, site)
                if (batch.stage != 0 || batch.barrel.varbit != 0) continue
                for (recipe in recipes) {
                    if (batch.nextIngredient(recipe) == null) continue
                    val capacity = containers(bot, recipe, 8).sumOf { it.amount * if (it.id == KEG) 4 else 1 }
                    if (capacity < 8) continue
                    if (batch.recipe == null && ownsBatch(bot, recipe)) continue
                    val supplies = ingredients(bot, site, recipe, batch)
                    if (supplies.all { bot.itemTracker.count(it.id) >= it.amount }) {
                        return BrewAleBotScript(bot, site, recipe, supplies)
                    }
                }
            }
            return null
        }

        private fun eligible(bot: Bot) = bot.isRealBot() && System.currentTimeMillis() >= bot.brewingRetryAt &&
            ActionSafety.NON_COMBAT.allows(bot) && BotCombatActionHandler.mayGainExperience(bot, SKILL_COOKING)

        private fun preferredSites(bot: Bot) =
            Brewery.entries.sortedBy { it.approach.computeLongestDistance(bot.position) }

        private fun ownsBatch(bot: Bot, recipe: BrewRecipe): Boolean {
            val glasses = bot.itemTracker.count(recipe.glass).toLong() + bot.itemTracker.count(recipe.matureGlass)
            val kegPints = (1..4).sumOf { pints ->
                pints * (bot.itemTracker.count(recipe.keg(false, pints)).toLong() +
                    bot.itemTracker.count(recipe.keg(true, pints)))
            }
            return glasses + kegPints >= 8
        }

        private fun containers(bot: Bot, recipe: BrewRecipe?, pints: Int): List<Item> {
            val kegs = if (recipe == BrewRecipe.KELDA_STOUT) 0 else minOf((pints + 3) / 4, bot.itemTracker.count(KEG))
            val glasses = minOf((pints - kegs * 4).coerceAtLeast(0), bot.itemTracker.count(GLASS))
            return listOfNotNull(if (kegs > 0) Item(KEG, kegs) else null,
                if (glasses > 0) Item(GLASS, glasses) else null)
        }

        private fun ingredients(bot: Bot, site: Brewery, recipe: BrewRecipe, batch: BrewingBatch): List<Item> {
            val plan = mutableListOf<Item>()
            fun require(id: Int, amount: Int) {
                if (amount > 0) plan += Item(id, amount)
            }
            val main = recipe.quantity - batch.ingredients
            if (recipe == BrewRecipe.CIDER) {
                val mush = minOf(main, bot.itemTracker.count(APPLE_MUSH))
                val toPress = main - mush
                require(APPLE_MUSH, mush)
                if (toPress > 0) {
                    require(APPLE, (toPress - if (batch.pressed) 1 else 0) * 4)
                    require(BUCKET, 1)
                }
            } else {
                require(WATER, 2 - batch.water)
                require(MALT, 2 - batch.malt)
                require(recipe.ingredient, main)
            }
            if (bot.itemTracker.count(YEAST) > 0) require(YEAST, 1) else {
                require(POT, 1)
                require(site.currency, site.yeastPrice)
            }
            return plan
        }
    }

    override suspend fun run(): Boolean {
        val success = withTimeoutOrNull(240_000) {
            pack() && if (recipe == null) collect() else start(recipe)
        } == true
        if (!success) bot.brewingRetryAt = System.currentTimeMillis() + 300_000
        return true
    }

    private suspend fun pack(): Boolean {
        if (bot.inventory.containsAll(supplies)) return valid()
        val bank = handler.webWalkToNearestBank(fallback = false) ?: return false
        if (!valid() || !handler.banking.openNative(bank) { valid() }) return false
        for (item in supplies) {
            val missing = item.amount - bot.inventory.computeAmountForId(item.id)
            if (missing <= 0) continue
            val withdrawal = Item(item.id, missing)
            if (!bot.inventory.hasSpaceForAll(listOf(withdrawal))) {
                if (!handler.banking.depositInventory(supplies.map { it.id }.toSet())) return false
            }
            if (!handler.banking.withdrawUnnoted(withdrawal) { valid() }) return false
        }
        return valid() && bot.inventory.containsAll(supplies) && handler.widgets.clickCloseInterface()
    }

    private suspend fun start(brew: BrewRecipe): Boolean {
        if (!bot.inventory.contains(YEAST)) {
            val npc = bot.world.locator.findNpcs(site.approach, 8) { it.id == site.brewer }.firstOrNull() ?: return false
            if (!handler.interactions.approach(npc, timeout = 120.seconds, allowOutOfView = true) { valid() } ||
                !handler.inventory.useItem(POT).onNpc(npc) { valid() } ||
                !waitFor(8.seconds) { bot.inventory.contains(YEAST) }) return false
        }
        return fillBatch(batch, brew) { id ->
            if (id == APPLE_MUSH && !bot.inventory.contains(APPLE_MUSH)) {
                if (!batch.pressed && !use(APPLE, 7403) { batch.pressed }) return@fillBatch false
                if (!use(BUCKET, 7406) { bot.inventory.contains(APPLE_MUSH) }) return@fillBatch false
            }
            val before = bot.inventory.computeAmountForId(id)
            use(id, site.vat) { bot.inventory.computeAmountForId(id) < before }
        }
    }

    private suspend fun collect(): Boolean {
        return collectBatch(batch, {
            click(site.valve) { batch.barrel.varbit != 0 }
        }, {
            click(site.barrel) { !batch.barrel.waste }
        }, {
            when {
                bot.inventory.contains(KEG) && batch.barrel.recipe != BrewRecipe.KELDA_STOUT -> KEG
                bot.inventory.contains(GLASS) -> GLASS
                else -> null
            }
        }, { id ->
            val before = batch.barrel.pints
            use(id, site.barrel) { batch.barrel.pints < before }
        })
    }

    private fun fixture(id: Int) = bot.world.locator.findObjects(site.approach, 8) {
        it.id == id && it.position.z == site.approach.z
    }.firstOrNull()

    private suspend fun use(item: Int, id: Int, changed: () -> Boolean): Boolean {
        val target = fixture(id) ?: return false
        return handler.interactions.approach(target, timeout = 120.seconds, allowOutOfView = true) { valid() } &&
            handler.inventory.useItem(item).onObject(target) { valid() } && waitFor(8.seconds) { changed() }
    }

    private suspend fun click(id: Int, changed: () -> Boolean): Boolean {
        val target = fixture(id) ?: return false
        return handler.interactions.approach(target, timeout = 120.seconds, allowOutOfView = true) { valid() } &&
            handler.interactions.interact(1, target) { valid() } && waitFor(8.seconds) { changed() }
    }
}

internal suspend fun fillBatch(batch: BrewingBatch, recipe: BrewRecipe, add: suspend (Int) -> Boolean): Boolean {
    repeat(9) {
        val item = batch.nextIngredient(recipe) ?: return batch.fermenting
        if (!add(item)) return false
    }
    return batch.fermenting
}

internal suspend fun collectBatch(
    batch: BrewingBatch, transfer: suspend () -> Boolean, discard: suspend () -> Boolean,
    container: () -> Int?, draw: suspend (Int) -> Boolean
): Boolean {
    if (batch.barrel.varbit == 0 && (!batch.ready || !transfer())) return false
    if (batch.barrel.waste) return discard()
    repeat(8) {
        if (batch.barrel.pints == 0) return true
        val item = container() ?: return it > 0
        if (!draw(item)) return false
    }
    return batch.barrel.pints == 0
}
