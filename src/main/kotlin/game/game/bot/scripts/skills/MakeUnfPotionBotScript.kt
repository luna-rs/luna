package game.bot.scripts.skills

import api.bot.Suspendable.waitFor
import api.bot.script.InventoryBotScript
import api.bot.script.ProductionPlan
import api.bot.script.StationaryInventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.ownsProductionSupplies
import api.bot.script.productionBatch
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import game.skill.herblore.makeUnfPotion.MakeUnfActionItem
import game.skill.herblore.makeUnfPotion.UnfPotion
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.MakeItemDialogue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Combines one configured identified herb with vials of water through the normal make-item dialogue.
 *
 * [InventoryBotScript] supplies banking, zone travel, session expiry, and weak-action gating. After depositing
 * the previous inventory, each bank visit withdraws up to fourteen herbs and fourteen vials of water. The
 * smaller available stock limits the batch, allowing remaining partial batches without requesting absent inputs.
 * No reusable tool is needed; each conversion consumes one herb and one water vial.
 *
 * The existing [MakeUnfActionItem] validates the recipe's Herblore level and converts the inputs without
 * awarding experience. Both training and profit selection can prepare owned herbs, purchasing only missing
 * water vials through bounded startup acquisition. Selecting profit mode does not assume a market margin.
 * Current Herblore level is checked again before each production interaction. Successful stock exhaustion
 * queues matching finished-potion mixing once with the remaining budget; failed or paused work never chains.
 *
 * Three consecutive interactions without input consumption end the session. Unresolved banking requests
 * have a separate retry budget. Withdrawals are unnoted, verified, and bounded to fifteen seconds; failure ends
 * the script through the inherited banking hook. Snapshots retain the recipe, duration, candidate zones, and
 * retry counters rather than live inventory slots or actions.
 *
 * @param bot The bot running this script.
 * @property potion The unfinished-potion recipe to prepare throughout the session.
 * @param duration The session duration managed by the inherited lifecycle.
 * @param zones Candidate processing zones with existing banking and travel support.
 * @author lare96
 */
class MakeUnfPotionBotScript(
    bot: Bot,
    val potion: UnfPotion,
    duration: Duration,
    zones: MutableList<SubZone> = StationaryInventoryBotScript.zonesForSkill(SKILL_HERBLORE)
) : InventoryBotScript(bot, duration, zones) {
    override val verifiedProductionWithdrawals = true

    companion object {
        /**
         * Saved recipe and retry counters alongside inherited duration and candidate zones.
         * Restoring a session preserves its exhausted budgets instead of granting fresh attempts.
         *
         * @author lare96
         */
        class UnfPotionData : InventoryScriptData() {
            /** [UnfPotion] enum name used to reconstruct the configured recipe. */
            var recipe = ""
            var produced = false
            var continued = false
            var refillAttempted = false

            override fun load(data: JsonObject) {
                super.load(data)
                recipe = data.get("recipe")?.asString ?: ""
                produced = data.get("produced")?.asBoolean ?: false
                continued = data.get("continued")?.asBoolean ?: false
                refillAttempted = data.get("refill_attempted")?.asBoolean ?: false
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("recipe", recipe)
                data.addProperty("produced", produced)
                data.addProperty("continued", continued)
                if (refillAttempted) data.addProperty("refill_attempted", true)
            }
        }
    }

    /** Permanent Herblore level required for selection and startup validation. */
    val requiredLevel = potion.level
    /** One identified herb and one water vial, the minimum supplies for a single conversion. */
    private val materials = listOf(potion.herbItem, Item(UnfPotion.VIAL_OF_WATER))
    private var produced = false
    private var continued = false
    private var refillAttempted = false

    /**
     * Restores the recipe, session configuration, and retry budgets from saved state.
     * Initialization still checks current supplies and bot safety before the restored script can run.
     *
     * @param bot The bot that owns the saved script.
     * @param data Previously serialized unfinished-potion state.
     */
    constructor(bot: Bot, data: UnfPotionData) :
        this(bot, UnfPotion.valueOf(data.recipe), data.duration, data.zones) {
        restoreInventoryState(data)
        produced = data.produced
        continued = data.continued
        refillAttempted = data.refillAttempted
    }

    /**
     * Checks permanent level and one owned identified herb; missing water is acquired during startup.
     */
    fun isEligible(): Boolean = bot.skill(SKILL_HERBLORE).staticLevel >= requiredLevel &&
            bot.ownsProductionSupplies(listOf(potion.herbItem))

    override suspend fun preparePlannedInputs(plan: ProductionPlan): Boolean {
        if (!awaitActionSafety()) { stop(); return false }
        val water = UnfPotion.VIAL_OF_WATER
        val useful = HerbloreVialRefill.usableOperations(bot, plan, includeWater = false)
        if (useful == 0) { stop(); return false }
        if (useful < plan.operations && plan.completedOperations == 0) plan.limitVialRefillBatch(useful)
        if (!refillAttempted && HerbloreVialRefill.owned(bot, water) < plan.target(water)) {
            HerbloreVialRefill.buyMissing(bot, plan)
        }
        if (!HerbloreVialRefill.bankNotes(bot, plan)) { stop(); return false }
        if (!refillAttempted) {
            refillAttempted = true
            if (prepareMissingPlannedSupplies(plan)) return false
        }
        val usable = HerbloreVialRefill.usableOperations(bot, plan, includeWater = true)
        if (usable == 0) { stop(); return false }
        if (usable < plan.operations && plan.completedOperations == 0) plan.limitVialRefillBatch(usable)
        return true
    }

    override fun prepareMissingPlannedSupplies(plan: ProductionPlan): Boolean {
        if (!plan.refillVials || !isActionSafe()) return false
        val fill = plannedFilling(bot, plan, HerbloreVialRefill.EMPTY_VIAL, UnfPotion.VIAL_OF_WATER,
            plan.remainingOperations.toLong(), remainingDuration()) ?: return false
        bot.scriptStack.pushHead(fill)
        return true
    }

    override suspend fun beforeInventoryInit(): Boolean {
        if (produced && HerbloreProduction.owned(bot, potion.herb) < 1) {
            queueContinuation()
            stop()
            return false
        }
        return isEligible() && HerbloreProduction.prepare(bot, potion.herb, UnfPotion.VIAL_OF_WATER)
    }

    /** Returns up to fourteen balanced input pairs, or an empty batch when either banked ingredient is missing. */
    fun bankBatch(): List<Item> = bot.productionBatch(materials)

    override fun withdraw(): List<Item> = productionWithdraw(materials, levelEligible = bot.skill(SKILL_HERBLORE).staticLevel >= requiredLevel)

    override fun bankWithdraw(): List<Item> = bankBatch().also {
        if (it.isEmpty()) {
            queueContinuation()
            stop()
        }
    }

    /**
     * Continues verified production once, retaining the remaining budget and rejecting interrupted work.
     */
    private fun queueContinuation() {
        if (!allowsLegacyContinuation()) return
        if (!produced || continued || isPaused() || isTerminated() || productionRetriesExhausted() || !isActionSafe()) return
        val remaining = remainingDuration()
        if (remaining <= Duration.ZERO) return
        continued = true
        HerbloreProduction.afterUnfinished(bot, potion, remaining)?.let { bot.scriptStack.softPushHead(it) }
    }

    override suspend fun onInventoryBankRequested(): Boolean = requestProductionBank(hasMaterials())

    /** Whether inventory currently holds a complete pair of the configured recipe's inputs. */
    private fun hasMaterials() = bot.inventory.containsAll(materials)

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(hasMaterials(), levelEligible = bot.skill(SKILL_HERBLORE).level >= requiredLevel)) return true
        val inputBefore = bot.inventory.computeAmountForId(potion.herb)
        val outputBefore = bot.inventory.computeAmountForId(potion.id)
        try {
            attemptProduction(materials.first().id) { startProduction() }
        } finally {
            if (bot.inventory.computeAmountForId(potion.herb) < inputBefore ||
                bot.inventory.computeAmountForId(potion.id) > outputBefore) produced = true
        }
        return true
    }

    /** Uses a water vial on the identified herb, waits for the single-recipe dialogue, and requests the batch. */
    private suspend fun startProduction(): Boolean {
        if (!handler.inventory.useItem(UnfPotion.VIAL_OF_WATER).onItem(potion.herb)) return false
        if (!waitFor(3.seconds) { MakeItemDialogue::class in bot.overlays }) return false
        val amount = materials.minOf { bot.inventory.computeAmountForId(it.id) / it.amount }
        handler.widgets.clickMakeItem(0, amount)
        return true
    }

    override suspend fun finish() {
        bot.actions.first(MakeUnfActionItem::class.java)?.interrupt()
    }

    override fun snapshot(): UnfPotionData = UnfPotionData().also {
        it.recipe = potion.name
        it.produced = produced
        it.continued = continued
        it.refillAttempted = refillAttempted
        saveInventoryState(it)
    }
}
