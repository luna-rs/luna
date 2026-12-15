package game.skill.cooking.brewing

/**
 * Recipes represented by the #377 vat and barrel transforms.
 *
 * @author lare96
 */
enum class BrewRecipe(
    val ingredient: Int, val quantity: Int, val level: Int, val experience: Double,
    val glass: Int, val matureGlass: Int, val vatBase: Int, val barrelBase: Int
) {
    DWARVEN_STOUT(5994, 4, 19, 215.0, 1913, 5747, 4, 8),
    ASGARNIAN_ALE(5996, 4, 24, 248.0, 1905, 5739, 10, 16),
    GREENMANS_ALE(255, 4, 29, 281.0, 1909, 5743, 16, 24),
    WIZARDS_MIND_BOMB(5998, 4, 34, 314.0, 1907, 5741, 22, 32),
    DRAGON_BITTER(6000, 4, 39, 347.0, 1911, 5745, 28, 40),
    MOONLIGHT_MEAD(6004, 4, 44, 380.0, 2955, 5749, 34, 48),
    AXEMANS_FOLLY(6043, 1, 49, 413.0, 5751, 5753, 40, 56),
    CHEFS_DELIGHT(1975, 4, 54, 446.0, 5755, 5757, 46, 64),
    SLAYERS_RESPITE(6002, 4, 59, 479.0, 5759, 5761, 52, 72),
    CIDER(5992, 4, 14, 182.0, 5763, 5765, 58, 80),
    KELDA_STOUT(6113, 1, 22, 0.0, 6118, 6118, 68, 3);

    fun keg(mature: Boolean, pints: Int): Int =
        (if (mature) 5851 else 5771) + barrelBase - 8 + (pints - 1) * 2
}
