
package api.bot.skill

import api.bot.script.TripKit
import api.bot.script.TripNeed
import api.attr.Attr
import api.bot.action.trading.BotTradeIntentions
import api.bot.action.trading.BotGearDemand
import io.luna.game.model.mob.bot.Bot
import api.bot.script.BotScript
import api.bot.script.TargetingZonedBotScript
import api.bot.zone.SubZone
import api.predef.*
import game.skill.mining.Pickaxe
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.Entity
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Skill
import kotlinx.coroutines.withTimeoutOrNull
import java.util.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A base [BotScript] for bot-controlled skilling activities.
 *
 * This class integrates the shared skilling behaviour with the targeting, travelling, and banking lifecycle provided
 * by [TargetingZonedBotScript]. It validates skill and script requirements, selects a usable tool, requests banking when
 * necessary, checks tool availability during execution, and delegates skill-specific behaviour to subclasses.
 *
 * Tool selection considers the bot's skill level, available items, and personality. Missing tools use bounded
 * ordinary acquisition, with a short retry delay across failed sessions. Required tools must actually be owned
 * and usable at the current level; failed acquisition stops the session. Selected tools are replaced
 * after loss or a level drain, and banked replacements are collected before native interactions.
 * Gathering-tool reviews record useful one-copy upgrades for ordinary shopping and adopt owned upgrades at banks.
 *
 * Subclasses define the required level, available tools, additional requirements, and
 * skill-specific execution and banking behaviour.
 *
 * @param E The type of [Entity] targeted by this skilling script.
 * @param bot The bot running this skilling script.
 * @param duration How long this script should run before completing normally.
 * @param zones The candidate zones in which this script may operate.
 * @property skill The skill being trained by this script.
 * @author lare96
 */
abstract class SkillingBotScript<E : Entity>(
    bot: Bot,
    duration: Duration,
    zones: MutableList<SubZone>,
    val skill: Skill
) : TargetingZonedBotScript<E>(bot, duration, zones) {

    override val potionSkillId: Int? get() = skill.id.takeUnless { it == SKILL_FISHING }

    companion object {

        /**
         * A shared empty tool set used by scripts that do not require a skilling tool.
         *
         * This set is mutable but should be treated as read-only by callers.
         */
        val EMPTY_TOOL_SET = TreeSet<SkillingTool>()

        /**
         * Highest usable tier, best owned tool and review time, shared across sessions for each gathering skill.
         */
        private val toolReviews = Attr.map<Int, Triple<Int, Int, Long>>()

        /**
         * Failed acquisition delays are shared across sessions of each skill without delaying an owned replacement.
         */


        private val axeQuality = Axe.entries.associate { axe ->
            axe.id to axe.chances.values.sumOf { (minimum, maximum) -> minimum + maximum }
        }
        private val pickaxeQuality = Pickaxe.entries.associate { it.id to -it.speed }
    }

    /**
     * The tool selected for the current skilling session.
     *
     * This is initially resolved by [onInit] and may be replaced if the bot loses access to the selected tool.
     * A `null` value indicates that no tool is currently selected.
     */
    private var tool: SkillingTool? = null

    final override suspend fun onInit(resumed: Boolean): Boolean {
        val requiredLevel = levelRequired()

        // Check any level or subclass-defined requirements before doing setup work.
        if (skill.level < requiredLevel) {
            bot.log("I need $skill level $requiredLevel, but I only have ${skill.level}.")
            return false
        } else if (!requirements()) {
            bot.log("I don't meet the requirements for this skilling script.")
            return false
        }

        recoverMissingTool()
        tool = resolveTool()
        if (isPaused()) return false
        reviewToolUpgrade()
        if (skill.level < requiredLevel) return false
        val toolId = tool?.id
        if (toolId != null) {
            bot.log("Skilling setup complete. Using ${itemName(toolId)}.")
        } else if (tools().isNotEmpty()) {
            bot.log("Skilling setup failed. No usable required tool could be obtained.")
            return false
        }
        return true
    }

    final override suspend fun onBankRequestedTargeting(initial: Boolean): Boolean {
        if (initial) {
            val toolId = tool?.id
            if (bot.inventory.isFull) {
                // Always bank if inventory is full.
                bot.log("Requesting initial bank because my inventory is full.")
                return true
            }
            if (toolId == null) {
                // No selected tool needs to be withdrawn.
                bot.log("Skipping initial bank because no skilling tool needs to be withdrawn.")
                return false
            }

            // Bank if the selected tool is missing from both inventory and equipment.
            val needsTool = !hasCarriedItem(toolId)
            val optional = prepareOptionalSuppliesAtStart()
            if (needsTool) {
                bot.log("Requesting initial bank because I need to collect ${itemName(toolId)}.")
            } else if (optional) {
                bot.log("Requesting initial bank to collect owned skilling supplies.")
            } else {
                bot.log("Skipping initial bank because I am already carrying ${itemName(toolId)}.")
            }
            return needsTool || optional
        }
        if (!forceBanking && bot.inventory.isFull && handleFullInventory()) {
            return false
        }
        bot.log("Requesting bank after a skilling trip.")
        return true
    }

    /**
     * A skill may handle a full inventory locally. True defers banking; other skills bank as before.
     */
    protected open suspend fun handleFullInventory(): Boolean = false

    protected open fun prepareOptionalSuppliesAtStart(): Boolean = false

    final override suspend fun onBankOpen(initial: Boolean) {
        reviewToolUpgrade()
        if (skill.level < levelRequired() || tools().isNotEmpty() && tool == null ||
            tool?.let { skill.level < it.skillLevel } == true) {
            stop()
            return
        }
        val selected = tool
        val toolId = selected?.id
        if (toolId != null && !hasCarriedItem(toolId)) {
            val withdrawalId = toolIds(toolId).firstOrNull { it in bot.bank } ?: toolId
            if (!handler.banking.withdrawUnnoted(Item(withdrawalId)) {
                    !isPaused() && !isTerminated() && skill.level >= levelRequired() &&
                        skill.level >= selected.skillLevel
                } || !hasCarriedItem(toolId) ||
                skill.level < levelRequired() || skill.level < selected.skillLevel) {
                bot.log("I couldn't collect a usable ${itemName(toolId)}.")
                stop()
                return
            }
        }
        if (!isActionSafe() || isTerminated() || isPaused()) return
        onBankOpenSkilling(initial)
    }

    final override suspend fun onExecuteInZone(searching: Boolean) {
        if (!prepareCarriedTool()) return
        val selected = tool
        if (selected != null && selected.id !in bot.equipment &&
            EquipmentDefinition.ALL[selected.id].map { it.meetsAllRequirements(bot) }.orElse(false)) {
            // A tool still works from inventory when its wielding requirements are unmet.
            handler.equipment.equip(selected.id)
        }
        if (!isActionSafe() || isTerminated() || isPaused()) return
        if (skill.level < levelRequired() || selected?.let {
                skill.level < it.skillLevel || !hasCarriedItem(it.id)
            } == true) {
            stop()
            return
        }
        onExecuteSkilling(searching)
    }

    final override suspend fun onPrepareTargeting(): Boolean = prepareCarriedTool()

    /**
     * Resolves lost or unusable tools before the targeting layer can retry an existing focus.
     * A banked replacement requests ordinary banking; no viable replacement ends this session.
     * Tool-free activities retain their ordinary targeting flow.
     */
    private suspend fun prepareCarriedTool(): Boolean {
        if (skill.level < levelRequired()) {
            stop()
            return false
        }
        if (tools().isEmpty()) return true
        val selected = tool
        if (selected == null || skill.level < selected.skillLevel || !hasCarriedItem(selected.id)) {
            recoverMissingTool()
            tool = resolveTool()
        }
        val usable = tool
        if (usable == null || skill.level < levelRequired()) {
            stop()
            return false
        }
        if (!hasCarriedItem(usable.id)) {
            bankFor(toolNeed(usable))
            return false
        }
        return true
    }

    /**
     * The selected tool, which [onBankOpen] withdraws and which the bot keeps at the bank. Subclasses add their own
     * supplies with `super.tripKit() + ...`. `null` when no tool is selected.
     */
    override fun tripKit(): TripKit? = tool?.let { TripKit(toolNeed(it)) }

    private fun toolNeed(tool: SkillingTool) = TripNeed.Items(toolIds(tool.id).toSet(), filled = false, kept = true)

    /**
     * Allows a skill to recover its real detached tool before replacement selection, shopping or emergency fallback.
     */
    protected open suspend fun recoverMissingTool() {}

    /**
     * Returns the minimum skill level required to run this skilling script.
     *
     * The returned level is checked against [skill] during initialization.
     *
     * @return The required level in [skill].
     */
    abstract fun levelRequired(): Int

    /**
     * Executes the subclass-specific skilling behaviour.
     *
     * This is invoked when the base execution cycle does not need to recover a missing selected tool.
     * The base class may attempt to equip the selected tool before invoking this hook, but does not verify
     * that the equipment attempt succeeded.
     *
     * @param searching `true` when the targeting layer is searching for a new focus.
     */
    open suspend fun onExecuteSkilling(searching: Boolean) {

    }

    /**
     * Performs subclass-specific banking while the bank is open.
     *
     * This hook runs after the base class handles withdrawal of the selected tool, provided any required withdrawal
     * succeeds. Subclasses may use it to deposit gathered resources, withdraw supplies, or prepare inventory state
     * for the next skilling trip.
     *
     * @param initial `true` when this is considered the initial bank-open call.
     */
    open suspend fun onBankOpenSkilling(initial: Boolean) {

    }

    /**
     * Returns the tools available for selection by this skilling script.
     *
     * The set's ordering determines preference for bots that do not use personality-based shuffling.
     * Subclasses order tools from most preferred to least preferred. Current skill levels, ownership
     * and successful acquisition determine which candidates can actually be selected.
     *
     * Scripts that require no tool may return [EMPTY_TOOL_SET].
     *
     * @return A sorted set of candidate tools for this skilling script.
     */
    open fun tools(): SortedSet<SkillingTool> {
        return EMPTY_TOOL_SET
    }

    /**
     * Checks additional requirements before this skilling script starts.
     *
     * Subclasses may use this hook to validate requirements not covered by the normal skill level check, such as
     * quest progress, area access, required items, spellbooks, or account flags.
     *
     * @return `true` if the additional requirements are satisfied, or `false` otherwise.
     */
    open fun requirements(): Boolean {
        return true
    }

    /**
     * Preserves configured preference and personality shuffling, filtering by current skill level.
     * Suitable owned tools are considered before shopping, so missing upgrades cannot delay a bot that already
     * has usable equipment. The same order is retained when acquisition is actually necessary.
     * One deadline bounds the complete shopping attempt. Paused market errands retain control, while failed
     * attempts defer this skill briefly so another session cannot immediately repeat the same missing-tool work.
     * Ownership and skill eligibility are rechecked after every suspension before accepting a purchased tool.
     */
    private suspend fun resolveTool(): SkillingTool? {
        val configured = tools()
        if (configured.isEmpty()) return null
        val candidates = TreeSet(configured.comparator()).apply {
            addAll(configured)
            removeIf { skill.level < it.skillLevel }
        }
        val quality = toolQuality()
        val ordered = if (bot.personality.isDumb) candidates.shuffled() else if (quality.isEmpty()) candidates.toList()
            else candidates.sortedWith(compareByDescending<SkillingTool> { quality[it.id] ?: it.skillLevel }.thenBy { it.id })
        ordered.firstOrNull { skill.level >= it.skillLevel && ownsTool(it.id) }?.let {
            BotGearDemand.acquisitionFinished(bot, skill.id, true)
            return it
        }
        val deadline = BotGearDemand.acquisitionDeadline(bot, skill.id) ?: return null
        val remaining = deadline - System.currentTimeMillis()
        val acquired = if (remaining <= 0L) null else withTimeoutOrNull(remaining) {
            if (isPaused() || isTerminated()) return@withTimeoutOrNull null
            handler.shop.obtainGeneratedTool(ordered.map { it.id }, deadline)
            if (isPaused() || isTerminated()) return@withTimeoutOrNull null
            ordered.firstOrNull { skill.level >= it.skillLevel && ownsTool(it.id) }
        }
        if (!isPaused() && !isTerminated())
            BotGearDemand.acquisitionFinished(bot, skill.id, acquired != null)
        return acquired
    }

    /**
     * Recognizes gathering tools by their native effectiveness, independently of wielding requirements.
     * Other tools retain their configured ordering and do not generate speculative upgrades.
     */
    private fun toolQuality(): Map<Int, Int> = when (skill.id) {
        SKILL_WOODCUTTING -> axeQuality
        SKILL_MINING -> pickaxeQuality
        else -> emptyMap()
    }

    /**
     * Reviews one useful axe or pickaxe upgrade during preparation, keeping ordinary work as the fallback.
     * Owned upgrades are collected through normal banking; missing tools use the existing budgeted merchanting path.
     */
    private fun reviewToolUpgrade() {
        val quality = toolQuality()
        if (quality.isEmpty()) return
        fun candidates() = tools().filter { it.id in quality && skill.level >= it.skillLevel }
            .sortedWith(compareByDescending<SkillingTool> { quality.getValue(it.id) }.thenBy { it.id })
        fun bestOwned() = candidates().firstOrNull { ownsTool(it.id) }
        val owned = bestOwned()
        if (owned == null) return
        if (!bot.personality.isDumb) tool = owned
        val activeFor = duration.inWholeMilliseconds.coerceIn(0L, 8 * 60 * 60_000L) + 2 * 60 * 60_000L
        fun record(id: Int) {
            val satisfying = candidates().filter { quality.getValue(it.id) >= quality.getValue(id) }.map { it.id }
            BotTradeIntentions.recordToolUpgrade(bot, quality.keys, id, satisfying, retained = owned.id,
                activeForMillis = activeFor)
        }
        val better = candidates().filter { quality.getValue(it.id) > quality.getValue(owned.id) }
        if (better.isEmpty()) {
            record(owned.id)
            return
        }
        val now = System.currentTimeMillis()
        val reviews = bot.attributes()[toolReviews.attr]
        val last = reviews[skill.id]
        val best = better.first().id
        if (last?.first == best && last.second == owned.id && now - last.third < 30 * 60_000L) return
        record(owned.id)
        reviews[skill.id] = Triple(best, owned.id, now)
        if (!bot.personality.isIntelligent && !rand(bot.personality.intelligence)) return

        record(best)
    }

    /**
     * Checks live carried and banked forms, including a fishing vessel temporarily loaded with bait.
     */
    private fun ownsTool(id: Int): Boolean = hasCarriedItem(id) || toolIds(id).any { candidate ->
        candidate in bot.bank || ItemDefinition.ALL.get(candidate).map { definition ->
            definition.notedId.orElse(-1).let { it >= 0 && it in bot.inventory }
        }.orElse(false)
    }

    /**
     * Checks whether the bot currently carries the specified item.
     *
     * Both inventory and equipment are considered. Items stored exclusively in the bank do not satisfy this check.
     * Subclasses may also recognize alternate forms of the same carried tool.
     *
     * @param id The item ID to check.
     * @return `true` if the item is equipped or present in inventory, or `false` otherwise.
     */
    private fun hasCarriedItem(id: Int): Boolean {
        return toolIds(id).any { it in bot.equipment || it in bot.inventory }
    }

    /**
     * Returns usable forms of a tool in withdrawal preference order. Used consistently for ownership, banking,
     * and carried-tool checks when an activity transforms its tool.
     */
    protected open fun toolIds(id: Int): List<Int> = listOf(id)
}
