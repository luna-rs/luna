package game.skill.farming.calquat

import game.skill.farming.fruitTree.FruitTreeSapling
import game.skill.farming.patch.Crop
import io.luna.game.model.item.Item

/**
 * The sapling planted in the calquat patch. Experience and growth are from the wiki.
 *
 * @author cbartram
 */
enum class CalquatSapling(override val seedId: Int,
                          override val level: Int,
                          override val produce: Item,
                          override val plantXp: Double,
                          override val harvestXp: Double,
                          override val checkHealthXp: Double) : Crop {
    CALQUAT(seedId = 5503, level = 72, produce = Item(5980), plantXp = 129.5, harvestXp = 48.5, checkHealthXp = 12096.0);

    /**
     * The seedling, seven growing stages, then fully grown.
     */
    override val stages = 9

    /**
     * No source gives a chance for calquat trees. This is the chance of every fruit tree.
     */
    override val baseDiseaseChance = FruitTreeSapling.PALM.baseDiseaseChance
}
