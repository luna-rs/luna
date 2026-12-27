package game.skill.magic

/**
 * Represents a standard rune type.
 *
 * Each enum entry stores the item id for that rune. These ids are used when checking inventories, spell costs,
 * rune drops, shop stock, and other magic-related item requirements.
 *
 * @property id The item id for this rune.
 * @author lare96
 */
enum class Rune(val id: Int) {
    AIR(556),
    MIND(558),
    WATER(555),
    EARTH(557),
    FIRE(554),
    BODY(559),
    COSMIC(564),
    CHAOS(562),
    NATURE(561),
    LAW(563),
    DEATH(560),
    BLOOD(565),
    SOUL(566);

    companion object {

        /**
         * Maps rune item ids to their matching [Rune] entry.
         */
        val ID_TO_RUNE = entries.associateBy { it.id }
    }
}