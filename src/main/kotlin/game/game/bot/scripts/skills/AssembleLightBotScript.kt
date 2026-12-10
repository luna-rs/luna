package game.bot.scripts.skills

import api.bot.script.InventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.StationaryInventoryBotScript
import api.bot.script.ownsProductionSupplies
import api.bot.script.productionBatch
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.rebalanceWantedItems
import com.google.gson.JsonObject
import game.skill.firemaking.lightSource.LightAssembly
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Puts owned candles into owned empty candle lanterns through the normal item-on-item interaction.
 *
 * Each use makes one lantern, so every attempt converts a single pair. [InventoryBotScript] handles travel, banking,
 * session expiry and retries. Only owned parts are used; a missing part ends the session instead of being bought.
 * The finished lantern is lit later by [api.bot.action.BotLightSources] when the bot heads somewhere dark.
 *
 * @param bot The bot assembling lights.
 * @property assembly The light to assemble.
 * @param duration The session length managed by the inherited lifecycle.
 * @param zones Candidate processing zones with banking support.
 * @author cbartram
 */
class AssembleLightBotScript(
    bot: Bot,
    val assembly: LightAssembly,
    duration: Duration,
    zones: MutableList<SubZone> = StationaryInventoryBotScript.zonesForSkill(SKILL_CRAFTING)
) : InventoryBotScript(bot, duration, zones) {
    override val verifiedProductionWithdrawals = true

    companion object {
        /**
         * The saved assembly alongside the inherited duration, zones and retry counters.
         *
         * @author cbartram
         */
        class AssembleLightData : InventoryScriptData() {
            /**
             * The [LightAssembly] name.
             */
            var assembly = ""

            override fun load(data: JsonObject) {
                super.load(data)
                assembly = data.get("assembly")?.asString ?: ""
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("assembly", assembly)
            }
        }
    }

    /**
     * Restores the assembly, session configuration and retry budgets.
     */
    constructor(bot: Bot, data: AssembleLightData) :
        this(bot, LightAssembly.valueOf(data.assembly), data.duration, data.zones) {
        restoreInventoryState(data)
    }

    /**
     * Whether the bot owns one of each part across its inventory and bank.
     */
    fun isEligible(): Boolean = bot.ownsProductionSupplies(assembly.materials)

    override fun withdraw(): List<Item> = productionWithdraw(assembly.materials, requestMissing = false)

    override fun bankWithdraw(): List<Item> = bot.productionBatch(assembly.materials).also {
        if (it.isEmpty()) stop()
    }

    override suspend fun onInventoryBankRequested(): Boolean = requestProductionBank(hasMaterials())

    /**
     * Whether the inventory holds at least one complete pair of parts.
     */
    private fun hasMaterials() = bot.inventory.containsAll(assembly.materials)

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(hasMaterials())) return true
        attemptProduction(assembly.part) {
            handler.inventory.useItem(assembly.part).onItem(assembly.base)
        }
        return true
    }

    /**
     * Clears a temporary lantern want as soon as it is met, before lighting the lantern uses up the unlit item.
     */
    override suspend fun finish() {
        bot.preferences.rebalanceWantedItems()
    }

    override fun snapshot(): AssembleLightData = AssembleLightData().also {
        it.assembly = assembly.name
        saveInventoryState(it)
    }
}
