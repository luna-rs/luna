package engine.bot.dashboard

/**
 * The images of the world map that the dashboard shows bots on, as `map.json` lists them:
 * ```
 * {"images": [{"file": "surface-0-1c291ca3.png", "band": "SURFACE", "plane": 0,
 *              "minX": 2048, "minY": 2560, "maxX": 3839, "maxY": 4031, "scale": 2}]}
 * ```
 *
 * @author cbartram
 */
data class DashboardMap(val images: List<DashboardMapImage>)

/**
 * One image. Tile `x, y` is a square with [scale] pixels on each side. Its top left corner is `(x - minX) * scale` from
 * the left and `(maxY - y) * scale` from the top, so north is up.
 *
 * @property file The name of the PNG, which changes with its content.
 * @property band The name of the [DashboardMapBand] it shows.
 * @property plane The plane it shows, from 0 to 3.
 * @property minX The lowest x on it.
 * @property minY The lowest y on it.
 * @property maxX The highest x on it.
 * @property maxY The highest y on it.
 * @property scale The number of pixels along the side of a tile.
 * @author cbartram
 */
data class DashboardMapImage(val file: String,
                             val band: String,
                             val plane: Int,
                             val minX: Int,
                             val minY: Int,
                             val maxX: Int,
                             val maxY: Int,
                             val scale: Int)

/**
 * A part of the world that has images of its own. The bands lie north of each other, with empty space between them.
 *
 * @property tiles The y of every tile in the band.
 * @author cbartram
 */
enum class DashboardMapBand(val tiles: IntRange) {

    /**
     * The surface of the world.
     */
    SURFACE(0..4095),

    /**
     * Places that are elsewhere in the story, such as Zanaris and the minigames.
     */
    SPECIAL(4096..6399),

    /**
     * Everything underground, 6400 tiles north of the surface above it.
     */
    DUNGEONS(6400..16383)
}
