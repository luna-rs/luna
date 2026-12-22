package game.skill.farming.spiritTree

import game.skill.farming.patch.Crop
import game.skill.farming.tree.TreeSapling
import io.luna.game.model.item.Item

/**
 * The sapling planted in spirit tree patches. Experience and growth are from the wiki.
 *
 * @author cbartram
 */
enum class SpiritTreeSapling(override val seedId: Int,
                             override val level: Int,
                             override val plantXp: Double,
                             override val checkHealthXp: Double) : Crop {
    SPIRIT(seedId = 5375, level = 83, plantXp = 199.5, checkHealthXp = 19301.8);

    /**
     * The seedling, eleven growing stages, then fully grown.
     */
    override val stages = 13

    /**
     * No source gives a chance for spirit trees. This is the chance of the magic tree, which grows as many stages.
     */
    override val baseDiseaseChance = TreeSapling.MAGIC.baseDiseaseChance

    /**
     * Unused, a spirit tree gives nothing to harvest.
     */
    override val produce = Item(seedId)
    override val harvestXp = 0.0
}
