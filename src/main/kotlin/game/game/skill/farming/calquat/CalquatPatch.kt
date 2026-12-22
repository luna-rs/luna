package game.skill.farming.calquat

import com.google.gson.JsonObject
import game.skill.farming.Farming
import game.skill.farming.GrowthEngine
import game.skill.farming.patch.Crop
import game.skill.farming.patch.PickablePatch
import game.skill.farming.tree.AbstractTreePatch

/**
 * Represents the calquat patch.
 * Uses varp [Farming.SPIRIT_TREE_PATCH_VARP].
 *
 * Once the fully grown tree has had its health checked it bears [MAX_FRUIT] fruit, which are picked one at a time and
 * grow back one at a time, every [FRUIT_CYCLE_MINUTES]. It is never chopped down, a spade removes the tree once it has no
 * fruit left.
 *
 * @author cbartram
 */
class CalquatPatch(location: CalquatPatchLocation) : AbstractTreePatch(location), PickablePatch {

    companion object {

        /**
         * The most fruit a calquat tree can bear (wiki).
         */
        const val MAX_FRUIT = 6

        /**
         * How many minutes it takes for one picked fruit to grow back (wiki).
         */
        const val FRUIT_CYCLE_MINUTES = 20
    }

    override val cycleMinutes = 160
    override val crops: List<Crop> = CalquatSapling.entries.toList()
    override val patchName = "calquat patch"
    override val harvestAnimation = Farming.PICK_FRUIT_ANIMATION
    override val uprootHint
        get() = if (healthChecked) "You need to pick all of the fruit first."
        else "You need to check the health of this tree first."

    /**
     * How much fruit is on the tree.
     */
    var fruit = 0

    /**
     * The time the fruit was last brought up to date, in epoch milliseconds.
     */
    var fruitUpdated = 0L

    /**
     * Checks the health of the fully grown tree, which then bears [MAX_FRUIT] fruit.
     */
    override fun checkHealth() {
        super.checkHealth()
        fruit = MAX_FRUIT
    }

    override fun canPick(): Boolean = isBearing() && fruit > 0

    override fun pick() {
        fruit--
    }

    override fun canChop(): Boolean = false

    override fun canUproot(): Boolean = isBearing() && fruit == 0

    /**
     * Grows back one fruit for every multiple of [FRUIT_CYCLE_MINUTES] passed since the fruit was last brought up to
     * date, up to [MAX_FRUIT].
     */
    override fun advanceTimers(now: Long): Boolean {
        val last = fruitUpdated
        fruitUpdated = now
        if (last <= 0L || !isBearing() || fruit >= MAX_FRUIT) {
            return false
        }
        val grown = GrowthEngine.boundaries(last, now, FRUIT_CYCLE_MINUTES)
        if (grown <= 0) {
            return false
        }
        fruit = minOf(MAX_FRUIT.toLong(), fruit + grown).toInt()
        return true
    }

    /**
     * @return True if the tree is fully grown and has had its health checked, so it bears fruit.
     */
    private fun isBearing(): Boolean = harvestReady() && healthChecked

    /**
     * Weeds are 0 (full weeds) to 3 (raked). The seedling is 4 and the growing stages 5 to 11. The grown tree is 12 plus
     * its fruit. The diseased growing stages are 19 to 25 and the dead ones 26 to 32. The tree waiting to have its health
     * checked is 34.
     */
    override fun encode(): Int {
        if (needsRaking()) {
            return MAX_WEEDS - weeds
        }
        if (crop == null) {
            return MAX_WEEDS
        }
        return when {
            dead -> 26 + stage - 2
            diseased -> 19 + stage - 2
            !harvestReady() -> 4 + stage - 1
            !healthChecked -> 34
            else -> 12 + fruit
        }
    }

    override fun onReset() {
        super.onReset()
        fruit = 0
        fruitUpdated = 0L
    }

    override fun saveExtra(obj: JsonObject) {
        super.saveExtra(obj)
        obj.addProperty("fruit", fruit)
        obj.addProperty("fruit_updated", fruitUpdated)
    }

    override fun loadExtra(obj: JsonObject) {
        super.loadExtra(obj)
        fruit = obj.get("fruit")?.asInt ?: 0
        fruitUpdated = obj.get("fruit_updated")?.asLong ?: 0L
    }
}
