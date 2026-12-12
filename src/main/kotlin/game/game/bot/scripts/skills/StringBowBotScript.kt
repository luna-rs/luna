package game.bot.scripts.skills

import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.script.InventoryBotScript
import engine.bot.speech.BotConversationPool.ConversationSpeech
import engine.bot.coordinator.skill.SkillingCoordinator.Companion.profitMode
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.StationaryInventoryBotScript
import api.bot.script.productionBatch
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import game.skill.fletching.stringBow.Bow
import game.skill.fletching.stringBow.StringBowAction
import game.skill.crafting.textileCrafting.Textile
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.MakeItemDialogue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

/**
 * Strings one configured bow type using owned unstrung bows and bow strings obtained during startup if missing.
 * A single unstrung bow qualifies; bank withdrawals balance both inputs up to fourteen pairs, including
 * the last partial batch. Production uses the ordinary item interaction and make dialogue, with conversion
 * and experience supplied by [StringBowAction]. Arrow shafts are excluded because they cannot be strung.
 *
 * [InventoryBotScript] supplies travel, verified banking, safety, session expiry, and bounded retries.
 * Saved scripts retain their bow, zones, duration, and retry counters. Missing strings first use a prepared item-market
 * seller, then shops, then a bounded flax-and-spinning prerequisite. Native production progress permits
 * another refill; a failed prerequisite cannot repeatedly rebuild the same child chain.
 *
 * @param bot The bot stringing bows.
 * @property bow The bow recipe used throughout the session.
 * @param duration The session duration.
 * @param zones Existing processing zones with bank and travel support.
 * @author lare96
 */
class StringBowBotScript(
    bot: Bot,
    val bow: Bow,
    duration: Duration,
    zones: MutableList<SubZone> = StationaryInventoryBotScript.zonesForSkill(SKILL_FLETCHING)
) : InventoryBotScript(bot, duration, zones) {
    override val ambientProductionTopic = ConversationSpeech.FLETCHING
    override val trainingSkill = SKILL_FLETCHING

    override val verifiedProductionWithdrawals = true

    init {
        require(bow != Bow.ARROW_SHAFT) { "ARROW_SHAFT bow type cannot be used with this script." }
    }

    companion object {
        /**
         * Saved bow recipe and inherited session/retry state.
         *
         * @author lare96
         */
        class StringBowData : InventoryScriptData() {
            /** Bow enum retained under its existing snapshot field name. */
            var bow: Bow = Bow.SHORTBOW
            var supplyAttempts = 0
            var supplyDeadline = 0L
            var purchaseDeadline = 0L

            override fun load(data: JsonObject) {
                super.load(data)
                bow = Bow.valueOf(data.get("bow").asString)
                supplyAttempts = data.get("supplyAttempts")?.asInt ?: 0
                supplyDeadline = data.get("supplyDeadline")?.asLong ?: 0L
                purchaseDeadline = data.get("purchaseDeadline")?.asLong ?: 0L
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("bow", bow.name)
                data.addProperty("supplyAttempts", supplyAttempts)
                data.addProperty("supplyDeadline", supplyDeadline)
                data.addProperty("purchaseDeadline", purchaseDeadline)
            }
        }
    }

    /** Permanent Fletching level required for selection and startup. */
    val requiredLevel = bow.level
    /** One matching unstrung bow and string, the minimum complete recipe. */
    private val materials = listOf(bow.unstrungItem, Item(Bow.BOW_STRING))
    private var supplyAttempts = 0
    private var supplyDeadline = 0L
    private var purchaseDeadline = 0L

    /** Restores the legacy bow field together with saved zones and shared retry counters. */
    constructor(bot: Bot, data: StringBowData) : this(bot, data.bow, data.duration, data.zones) {
        restoreInventoryState(data)
        supplyAttempts = data.supplyAttempts
        supplyDeadline = data.supplyDeadline
        purchaseDeadline = data.purchaseDeadline
    }

    /**
     * Checks permanent level and an owned unstrung bow, leaving missing strings to startup acquisition.
     */
    fun isEligible(): Boolean = bot.skill(SKILL_FLETCHING).staticLevel >= requiredLevel &&
            FletchingProduction.owned(bot, bow.unstrung) > 0

    /** Returns up to fourteen balanced pairs, capped by the smaller bank stock. */
    fun bankBatch(): List<Item> = bot.productionBatch(materials)

    private fun supplyTime(): Duration {
        val remaining = remainingDuration()
        if (supplyDeadline > 0) duration = minOf(remaining,
            (supplyDeadline - System.currentTimeMillis()).milliseconds)
        return duration
    }

    private suspend fun prepareStrings(): Boolean {
        if (supplyTime() <= Duration.ZERO || !bot.profitMode &&
            !BotCombatActionHandler.wantsToTrain(bot, SKILL_FLETCHING)) return false
        if (FletchingProduction.owned(bot, Bow.BOW_STRING) > 0 &&
            !handler.shop.hasPendingSkillingRestock(Bow.BOW_STRING)) return true
        val bows = FletchingProduction.owned(bot, bow.unstrung)
        if (bows == 0L || supplyAttempts >= 1 || !isActionSafe() ||
            bot.fletching.staticLevel < requiredLevel) return false
        if (supplyDeadline == 0L) supplyDeadline = System.currentTimeMillis() + duration.inWholeMilliseconds
        if (purchaseDeadline == 0L) purchaseDeadline = minOf(supplyDeadline, System.currentTimeMillis() + 120_000L)
        val ready = handler.shop.restockSkillingSupply(Bow.BOW_STRING, fallbackTarget = 28,
            deadlineMillis = purchaseDeadline, activityDeadlineMillis = supplyDeadline,
            maximumUseful = bows.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (isPaused()) return false
        supplyAttempts++
        val remaining = supplyTime()
        if (remaining <= Duration.ZERO || !isActionSafe()) return false
        if (ready) return true
        val flax = FletchingProduction.owned(bot, SpinTextileBotScript.FLAX)
        if (bot.totalItemAmount(Bow.BOW_STRING) > 0 ||
            flax == 0L ||
            !BotCombatActionHandler.mayGainExperience(bot, SKILL_CRAFTING) ||
            bot.crafting.staticLevel < Textile.BOWSTRING.level &&
            !BotCombatActionHandler.wantsToTrain(bot, SKILL_CRAFTING)) return false
        val target = minOf(flax, FletchingProduction.owned(bot, bow.unstrung), Int.MAX_VALUE.toLong()).toInt()
        if (target == 0) return false
        // Both recipes take two ticks per item. Reserve part of the session to use the strings.
        val spinningTime = remaining / 2
        if (spinningTime <= Duration.ZERO) return false
        bot.scriptStack.pushHead(SpinTextileBotScript(bot, spinningTime, supplyTarget = target,
            supplyDeadline = System.currentTimeMillis() + spinningTime.inWholeMilliseconds))
        return false
    }

    override suspend fun beforeInventoryInit(): Boolean = productionPlan != null || prepareStrings()

    override fun withdraw(): List<Item> = productionWithdraw(materials,
        levelEligible = bot.skill(SKILL_FLETCHING).staticLevel >= requiredLevel)

    override fun bankWithdraw(): List<Item> = bankBatch().also { if (it.isEmpty()) stop() }

    override suspend fun onInventoryBankRequested(): Boolean {
        if (productionPlan == null && (FletchingProduction.owned(bot, Bow.BOW_STRING) == 0L ||
            handler.shop.hasPendingSkillingRestock(Bow.BOW_STRING)) &&
            FletchingProduction.owned(bot, bow.unstrung) > 0 && !prepareStrings()) {
            if (!isPaused()) stop()
            return false
        }
        return requestProductionBank(hasMaterials())
    }

    /** Whether the carried inputs can produce at least one configured bow. */
    private fun hasMaterials(): Boolean = bot.inventory.containsAll(materials)

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(hasMaterials(), levelEligible = bot.skill(SKILL_FLETCHING).level >= requiredLevel)) return true
        val before = bot.inventory.computeAmountForId(bow.unstrung)
        attemptProduction(bow.unstrung) { startProduction() }
        if (bot.inventory.computeAmountForId(bow.unstrung) < before) {
            supplyAttempts = 0
            purchaseDeadline = 0L
        }
        return true
    }

    /** Opens the native single-recipe dialogue and requests the carried balanced batch. */
    private suspend fun startProduction(): Boolean {
        if (!handler.inventory.useItem(Bow.BOW_STRING).onItem(bow.unstrung)) return false
        if (!waitFor(3.seconds) { MakeItemDialogue::class in bot.overlays }) return false
        val amount = materials.minOf { bot.inventory.computeAmountForId(it.id) }
        handler.widgets.clickMakeItem(0, amount)
        return true
    }

    override suspend fun finish() {
        bot.actions.first(StringBowAction::class.java)?.interrupt()
    }

    override fun snapshot(): StringBowData = StringBowData().also {
        it.bow = bow
        saveInventoryState(it)
        it.supplyAttempts = supplyAttempts
        it.supplyDeadline = supplyDeadline
        it.purchaseDeadline = purchaseDeadline
    }
}
