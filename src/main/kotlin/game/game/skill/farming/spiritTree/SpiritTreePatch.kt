package game.skill.farming.spiritTree

import api.predef.*
import game.skill.farming.Farming
import game.skill.farming.patch.Crop
import game.skill.farming.tree.AbstractTreePatch
import io.luna.game.model.mob.Player

/**
 * Represents any spirit tree patch.
 * Uses varp [Farming.SPIRIT_TREE_PATCH_VARP].
 *
 * Once a fully grown spirit tree has had its health checked, it sends its owner to the other spirit trees and they send
 * the owner back. It cannot be chopped down, a spade removes it.
 *
 * @author cbartram
 */
class SpiritTreePatch(location: SpiritTreePatchLocation) : AbstractTreePatch(location) {

    companion object {

        /**
         * The Farming levels that each allow one more spirit tree to be planted at the same time (wiki).
         */
        private val TREE_LEVELS = listOf(83, 88, 93)

        /**
         * Returns how many spirit trees a player of Farming [level] can have planted at the same time.
         */
        fun maximumTrees(level: Int): Int = TREE_LEVELS.count { level >= it }

        /**
         * Returns the patches in which [plr] has a spirit tree that can be travelled with.
         */
        fun grown(plr: Player): List<SpiritTreePatchLocation> {
            Farming.update(plr)
            val patches = Farming.patches(plr)
            return SpiritTreePatchLocation.entries.filter { (patches.getValue(it) as SpiritTreePatch).canTravel() }
        }
    }

    override val cycleMinutes = 320
    override val crops: List<Crop> = SpiritTreeSapling.entries.toList()
    override val patchName = "spirit tree patch"
    override val uprootHint = "You need to check the health of this tree first."

    /**
     * Unused, nothing is harvested from a spirit tree.
     */
    override val harvestAnimation = Farming.DIG_ANIMATION

    /**
     * @return True if the tree is fully grown and has had its health checked, so it can be travelled with.
     */
    fun canTravel(): Boolean = harvestReady() && healthChecked

    override fun canChop(): Boolean = false

    override fun canUproot(): Boolean = canTravel()

    override fun plantingBlock(plr: Player): String? {
        val planted = Farming.patches(plr).values.count { it is SpiritTreePatch && it.hasPlant() }
        val maximum = maximumTrees(plr.farming.level)
        return when {
            planted < maximum -> null
            maximum == 1 -> "You can only have one spirit tree planted at a time."
            else -> "You can only have $maximum spirit trees planted at a time."
        }
    }

    /**
     * Weeds are 0 (full weeds) to 3 (raked). The seedling is 8, the growing stages 9 to 19 and the grown tree 20. The
     * diseased growing stages are 21 to 31 and the dead ones 32 to 42. The tree waiting to have its health checked is 44.
     */
    override fun encode(): Int {
        if (needsRaking()) {
            return MAX_WEEDS - weeds
        }
        if (crop == null) {
            return MAX_WEEDS
        }
        return when {
            dead -> 32 + stage - 2
            diseased -> 21 + stage - 2
            harvestReady() && !healthChecked -> 44
            else -> 8 + stage - 1
        }
    }
}
