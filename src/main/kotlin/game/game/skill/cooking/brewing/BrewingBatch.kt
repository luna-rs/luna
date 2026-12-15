package game.skill.cooking.brewing

/**
 * Saved contents of one player's brewery. The vat and its receiving barrel can be occupied independently.
 *
 * @author lare96
 */
internal data class BrewingBatch(
    var water: Int = 0,
    var malt: Int = 0,
    var recipe: BrewRecipe? = null,
    var ingredients: Int = 0,
    var stage: Int = 0,
    var nextStageAt: Long = 0,
    var result: Outcome = Outcome.NORMAL,
    var barrel: Barrel = Barrel(),
    var pressed: Boolean = false
) {
    /**
     * The settled quality of a batch. The roll is made when yeast is added and saved with the clock.
     *
     * @author lare96
     */
    enum class Outcome { NORMAL, MATURE, SPOILED, UNFINISHED }

    /**
     * The transferred batch and its remaining pints.
     *
     * @author lare96
     */
    data class Barrel(val recipe: BrewRecipe? = null, val outcome: Outcome = Outcome.NORMAL, val pints: Int = 0) {
        val varbit: Int
            get() = when (outcome) {
                Outcome.SPOILED -> if (recipe == BrewRecipe.CIDER) 2 else 1
                Outcome.UNFINISHED -> 4
                else -> when {
                    recipe == null || pints == 0 -> 0
                    recipe == BrewRecipe.KELDA_STOUT -> 3
                    else -> recipe.barrelBase + pints - 1 + if (outcome == Outcome.MATURE) 128 else 0
                }
            }

        val waste get() = outcome == Outcome.SPOILED || outcome == Outcome.UNFINISHED

        fun output(container: Int): Pair<Int, Int>? {
            val brew = recipe ?: return null
            if (waste || pints == 0) return null
            val mature = outcome == Outcome.MATURE
            return when (container) {
                GLASS -> (if (mature) brew.matureGlass else brew.glass) to 1
                KEG -> if (brew == BrewRecipe.KELDA_STOUT) null else {
                    val taken = minOf(4, pints)
                    brew.keg(mature, taken) to taken
                }
                else -> null
            }
        }
    }

    val vatVarbit: Int
        get() {
            val brew = recipe ?: return when {
                malt > 0 -> 2
                water > 0 -> 1
                else -> 0
            }
            return when {
                stage < 4 -> brew.vatBase + minOf(stage, 2)
                result == Outcome.SPOILED -> if (brew == BrewRecipe.CIDER) 65 else 64
                result == Outcome.MATURE -> brew.vatBase + 4
                else -> brew.vatBase + 3
            }
        }

    val fermenting get() = stage in 1..3
    val ready get() = stage == 4

    fun nextIngredient(brew: BrewRecipe): Int? = when {
        stage != 0 || (recipe != null && recipe != brew) -> null
        brew == BrewRecipe.CIDER && (water > 0 || malt > 0) -> null
        brew != BrewRecipe.CIDER && water < 2 -> WATER
        brew != BrewRecipe.CIDER && malt < 2 -> MALT
        ingredients < brew.quantity -> brew.ingredient
        else -> YEAST
    }

    fun add(item: Int, level: Int, site: Brewery, now: Long, roll: () -> Int): String? {
        if (stage != 0) return "The vat already contains a batch."
        when (item) {
            WATER -> {
                if (water >= 2 || recipe != null) return "The vat does not need more water."
                water++
            }
            MALT -> {
                if (water != 2 || malt >= 2 || recipe != null) return "Add two buckets of water, then two barley malt."
                malt++
            }
            YEAST -> {
                val brew = recipe ?: return "Add the main ingredient before the yeast."
                if (ingredients != brew.quantity) return "Add the rest of the main ingredient before the yeast."
                if (level < brew.level) return "You need Cooking level ${brew.level} to brew this."
                stage = 1
                val interval = stageInterval(brew)
                nextStageAt = if (brew == BrewRecipe.KELDA_STOUT) now + interval else (now / interval + 1) * interval
                result = if (brew == BrewRecipe.KELDA_STOUT) Outcome.NORMAL else quality(roll())
            }
            else -> {
                val brew = BrewRecipe.entries.firstOrNull { it.ingredient == item } ?: return "That is not a brewing ingredient."
                if (recipe != null && recipe != brew) return "This vat already contains a different ingredient."
                if (brew == BrewRecipe.CIDER && (water > 0 || malt > 0)) return "Start cider in an empty vat."
                if (brew != BrewRecipe.CIDER && malt != 2) return "Add two buckets of water and two barley malt first."
                if (brew == BrewRecipe.KELDA_STOUT && site != Brewery.KELDAGRIM) return "Kelda hops must be brewed in Keldagrim."
                if (level < brew.level) return "You need Cooking level ${brew.level} to brew this."
                if (ingredients >= brew.quantity) return "The vat already has enough of that ingredient."
                recipe = brew
                ingredients++
            }
        }
        return null
    }

    fun advance(now: Long) {
        while (fermenting && now >= nextStageAt) {
            stage++
            nextStageAt = if (fermenting) nextStageAt + stageInterval(checkNotNull(recipe)) else 0
        }
    }

    fun transfer(): Double? {
        if (vatVarbit == 0 || barrel.varbit != 0) return null
        val brew = recipe
        val outcome = if (ready) result else Outcome.UNFINISHED
        val pints = when {
            !ready || outcome == Outcome.SPOILED -> 0
            brew == BrewRecipe.KELDA_STOUT -> 1
            else -> 8
        }
        barrel = Barrel(brew, outcome, pints)
        water = 0
        malt = 0
        recipe = null
        ingredients = 0
        stage = 0
        nextStageAt = 0
        result = Outcome.NORMAL
        return if (pints > 0) checkNotNull(brew).experience else 0.0
    }

    fun draw(container: Int): Int? {
        val (item, taken) = barrel.output(container) ?: return null
        val remaining = barrel.pints - taken
        barrel = if (remaining == 0) Barrel() else barrel.copy(pints = remaining)
        return item
    }

    fun discard(): Boolean {
        if (!barrel.waste) return false
        barrel = Barrel()
        return true
    }

    companion object {
        const val WATER = 1929
        const val BUCKET = 1925
        const val POT = 1931
        const val MALT = 6008
        const val YEAST = 5767
        const val GLASS = 1919
        const val KEG = 5769
        const val APPLE = 1955
        const val APPLE_MUSH = 5992
        const val FERMENTATION_INTERVAL = 640 * 60_000L

        fun stageInterval(recipe: BrewRecipe): Long = when (recipe) {
            BrewRecipe.KELDA_STOUT -> 5 * 60_000L
            else -> FERMENTATION_INTERVAL
        }

        fun quality(roll: Int): Outcome = when {
            roll < 16 -> Outcome.SPOILED
            roll < 22 -> Outcome.MATURE
            else -> Outcome.NORMAL
        }
    }
}
