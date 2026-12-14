package game.skill.runecrafting.equipTiara

import game.skill.runecrafting.enterAltar.Altar

/**
 * An enum representing headgear that can be used to enter an [Altar].
 *
 * @author lare96
 */
enum class Tiara(val id: Int, val config: Int) {
    AIR_TIARA(id = 5527,
              config = 1),
    MIND_TIARA(id = 5529,
               config = 2),
    WATER_TIARA(id = 5531,
                config = 4),
    EARTH_TIARA(id = 5535,
                config = 8),
    FIRE_TIARA(id = 5537,
               config = 16),
    BODY_TIARA(id = 5533,
               config = 32),
    COSMIC_TIARA(id = 5539,
                 config = 64),
    LAW_TIARA(id = 5545,
              config = 128),
    NATURE_TIARA(id = 5541,
                 config = 256),
    CHAOS_TIARA(id = 5543,
                config = 512),
    DEATH_TIARA(id = 5547,
                config = 1024);

    companion object {

        /**
         * The plain silver tiara that is bound into an altar's tiara.
         */
        const val PLAIN = 5525

        /**
         * The experience for binding each altar's tiara.
         */
        val BIND_EXPERIENCE = mapOf(
            Altar.AIR to 25.0,
            Altar.MIND to 27.5,
            Altar.WATER to 30.0,
            Altar.EARTH to 32.5,
            Altar.FIRE to 35.0,
            Altar.BODY to 37.5,
            Altar.COSMIC to 40.0,
            Altar.CHAOS to 42.5,
            Altar.NATURE to 45.0,
            Altar.LAW to 47.5,
            Altar.DEATH to 50.0
        )

        /**
         * Altars where bots can bind and use a working tiara.
         */
        val BOT_BINDABLE_ALTARS = BIND_EXPERIENCE.keys - Altar.DEATH

        /**
         * Mappings of [Tiara.id] to [Tiara] instances.
         */
        val ID_TO_TIARA = values().associateBy { it.id }
    }
}
