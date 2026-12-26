package game.obj.resource.fillable

import api.predef.*
import game.content.desertHeat.Waterskins
import game.content.priestInPeril.PriestInPeril
import game.skill.farming.Farming
import game.player.Sound
import com.google.common.collect.HashBiMap
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * A [FillableResource] implementation for water.
 *
 * @author lare96
 */
object WaterResource : FillableResource() {

    override val autoFillSingle = true

    /**
     * A [HashBiMap] of all empty container ids and their filled counterpart ids.
     */
    val FILLABLES = HashBiMap.create(mapOf(
            1923 to 1921, // Bowl -> Bowl of water
            229 to 227, // Vial -> Vial of water
            1925 to 1929, // Bucket -> Bucket of water
            1980 to 4458, // Cup -> Cup of water
            1935 to 1937 // Jug -> Jug of water
    ))

    /**
     * A list of just filled container ids.
     */
    val FILLED_IDS = FILLABLES.values.map { it }

    /**
     * A list of just empty container ids.
     */
    val EMPTY_IDS = FILLABLES.keys.map { it }

    /**
     * Containers accepted by water sources, including partly filled watering cans and waterskins.
     * The reversible food/container map remains separate because each type has several inputs and one full item.
     */
    val REFILLABLE_IDS = EMPTY_IDS + Farming.EMPTY_WATERING_CAN + Farming.WATERING_CANS.dropLast(1) + Waterskins.refillable

    /**
     * The names of all water resources.
     */
    private val NAMES = setOf("Fountain", "Well", "Pump", "Waterpump", "Water Barrel", "Water", "Sink")

    override fun isResource(obj: GameObjectDefinition): Boolean = NAMES.contains(obj.name)

    override fun registerResource(obj: GameObjectDefinition) {
        for (emptyId in REFILLABLE_IDS) {
            useItem(emptyId).onObject(obj.id()) {
                val source = gameObject
                if (emptyId == PriestInPeril.BUCKET && source.id == PriestInPeril.WELL &&
                    PriestInPeril.stage(plr) == PriestInPeril.UNLOCKED) {
                    PriestInPeril.offerWater(plr, usedItemIndex, source.position) { fill(it, emptyId, source) }
                } else fill(plr, emptyId, source)
            }
        }
    }

    override fun getFilled(empty: Int): Int? = when (empty) {
        in Waterskins.refillable -> Waterskins.FULL
        Farming.EMPTY_WATERING_CAN, in Farming.WATERING_CANS.dropLast(1) -> Farming.WATERING_CANS.last()
        else -> FILLABLES[empty]
    }

    override fun onFill(plr: Player, resourceObject: GameObject) {
        plr.animation(Animation(832))
        plr.playSound(if (resourceObject.def().name == "Well") Sound.WELL_FILL else Sound.TAP_FILL)
    }
}
