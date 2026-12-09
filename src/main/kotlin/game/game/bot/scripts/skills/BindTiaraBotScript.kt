package game.bot.scripts.skills

import api.bot.script.InventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.productionBatch
import api.predef.*
import com.google.gson.JsonObject
import game.skill.runecrafting.craftRune.CraftableRune
import game.skill.runecrafting.enterAltar.Altar
import game.skill.runecrafting.equipTiara.Tiara
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Binds plain tiaras into [altar]'s tiara at the altar inside its ruins.
 *
 * Each carried pair of a plain tiara and the altar's talisman is used on the altar through the normal item-on-object
 * interaction, which bindTiara.kts converts and rewards. The talisman is also the ruins entry item and is consumed by
 * binding, so the bot leaves through the altar's portal. Snapshots preserve the altar, duration, zones, and retry
 * counters.
 *
 * @param bot The bot running this script.
 * @property altar The altar whose tiara is bound.
 * @param duration The session duration managed by the inherited lifecycle.
 * @author cbartram
 */
class BindTiaraBotScript(bot: Bot, val altar: Altar, duration: Duration) :
    InventoryBotScript(bot, duration, mutableListOf(altar.zone)) {

    override val trainingSkill = SKILL_RUNECRAFTING

    override val verifiedProductionWithdrawals = true

    companion object {

        /**
         * Saved altar name alongside the inherited duration, zones, and retry counters.
         */
        class BindTiaraData : InventoryScriptData() {

            /**
             * The [Altar] name used to reconstruct the script.
             */
            var altar = ""

            override fun load(data: JsonObject) {
                super.load(data)
                altar = data.get("altar")?.asString ?: ""
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("altar", altar)
            }
        }
    }

    /**
     * Restores the altar, session configuration, and retry budgets from saved state.
     */
    constructor(bot: Bot, data: BindTiaraData) : this(bot, Altar.valueOf(data.altar), data.duration) {
        restoreInventoryState(data)
    }

    /**
     * The rune crafted at [altar], whose level gates binding its tiara.
     */
    private val rune = CraftableRune.ALTAR_TO_RUNE.getValue(altar)

    /**
     * One plain tiara and one talisman, the inputs for a single binding.
     */
    private val materials = listOf(Item(Tiara.PLAIN), Item(altar.talisman))

    private fun levelEligible() = bot.runecrafting.staticLevel >= rune.level

    private fun hasMaterials() = bot.inventory.containsAll(materials)

    /**
     * Uses owned supplies only. The production planner acquires missing inputs before this runs, and requesting them
     * here would raise the talisman's wanted target to a bulk stock amount.
     */
    override fun withdraw(): List<Item> =
        productionWithdraw(materials, levelEligible = levelEligible(), requestMissing = false)

    /**
     * Carries only as many pairs as the plan still needs, so spare talismans are not consumed.
     */
    override fun bankWithdraw(): List<Item> {
        val pairs = minOf(productionPlan?.remainingOperations ?: 1,
            bot.productionBatch(materials).minOfOrNull { it.amount } ?: 0)
        if (pairs < 1) {
            stop()
            return emptyList()
        }
        return materials.map { Item(it.id, pairs) }
    }

    override suspend fun onInventoryBankRequested(): Boolean = requestProductionBank(hasMaterials())

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(hasMaterials(), levelEligible())) return true
        val altarObject = world.locator.findObjects(altar.zone.area.centerPosition, altar.zone.area.tileRadius) {
            it.id == rune.insideAltarObject
        }.firstOrNull()
        attemptProduction(Tiara.PLAIN, available = altarObject != null, outputId = altar.tiara) {
            altarObject != null && handler.inventory.useItem(Tiara.PLAIN).onObject(altarObject)
        }
        return true
    }

    override fun snapshot(): BindTiaraData = BindTiaraData().also {
        it.altar = altar.name
        saveInventoryState(it)
    }
}
