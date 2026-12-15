package game.bot.scripts.skills

import api.bot.script.InventoryBotScript
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.script.ProductionRecipe
import api.bot.script.StationaryInventoryBotScript
import api.bot.script.productionBatch
import api.bot.zone.SubZone
import api.predef.SKILL_CRAFTING
import com.google.gson.JsonObject
import game.item.weaponPoison.CleaningCloth
import game.item.weaponPoison.PoisonableWeapon
import game.item.weaponPoison.WeaponPoison
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlin.time.Duration

/**
 * Makes cleaning cloths and coats ammunition through native inventory interactions.
 * An ammunition recipe uses a full vial on five rounds; banking and the production plan size the next load.
 *
 * @author lare96
 */
internal class WeaponTreatmentBotScript(
    bot: Bot,
    private val product: Int,
    duration: Duration,
    zones: MutableList<SubZone> = StationaryInventoryBotScript.zonesForSkill(SKILL_CRAFTING)
) : InventoryBotScript(bot, duration, zones) {
    override val verifiedProductionWithdrawals = true

    companion object {
        /**
         * Associates an inventory interaction with its native inputs and outputs.
         *
         * @author lare96
         */
        internal data class Treatment(val reagent: Int, val target: Int, val recipe: ProductionRecipe) {
            val materials: List<Item> get() = recipe.materials.map { (id, amount) -> Item(id, amount) }
        }

        /**
         * Treats the empty vial as a byproduct so it cannot justify production on its own.
         */
        internal val treatments: Map<Int, Treatment> = buildMap {
            put(CleaningCloth.CLOTH, Treatment(CleaningCloth.KARAMJAN_RUM, CleaningCloth.SILK,
                ProductionRecipe("cleaning-cloth", SKILL_CRAFTING, 1,
                    mapOf(CleaningCloth.KARAMJAN_RUM to 1, CleaningCloth.SILK to 1), emptySet(),
                    mapOf(CleaningCloth.CLOTH to 1), 0.0)))
            val amount = WeaponPoison.AMMUNITION_PER_VIAL
            for (weapon in PoisonableWeapon.entries.filter { it.type.ammunition }) {
                for (poison in WeaponPoison.entries) {
                    val product = poison.poisonedForm(weapon)
                    put(product, Treatment(poison.id, weapon.base, ProductionRecipe("weapon-poison:$product",
                        SKILL_CRAFTING, 1, mapOf(poison.id to 1, weapon.base to amount), emptySet(),
                        mapOf(product to amount, WeaponPoison.EMPTY_VIAL to 1), 0.0,
                        zeroValueByproducts = setOf(WeaponPoison.EMPTY_VIAL))))
                }
            }
        }

        /**
         * Persists the exact treatment alongside the normal inventory production state.
         *
         * @author lare96
         */
        class TreatmentData : InventoryScriptData() {
            var product = -1

            override fun load(data: JsonObject) {
                super.load(data)
                product = data.get("product")?.asInt ?: -1
            }

            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("product", product)
            }
        }
    }

    private val treatment = treatments.getValue(product)
    private val materials = treatment.materials

    constructor(bot: Bot, data: TreatmentData) : this(bot, data.product, data.duration, data.zones) {
        restoreInventoryState(data)
    }

    override fun withdraw(): List<Item> = productionWithdraw(materials, requestMissing = false)

    override fun bankWithdraw(): List<Item> = bot.productionBatch(materials).also {
        if (it.isEmpty()) stop()
    }

    override suspend fun onInventoryBankRequested(): Boolean = requestProductionBank(bot.inventory.containsAll(materials))

    override suspend fun onExecuteInZone(): Boolean {
        if (!productionReady(bot.inventory.containsAll(materials))) return true
        attemptProduction(treatment.reagent, outputId = product) {
            handler.inventory.useItem(treatment.reagent).onItem(treatment.target)
        }
        return true
    }

    override fun snapshot(): TreatmentData = TreatmentData().also {
        it.product = product
        saveInventoryState(it)
    }
}
