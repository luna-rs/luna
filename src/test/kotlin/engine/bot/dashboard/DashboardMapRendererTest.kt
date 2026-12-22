package engine.bot.dashboard

import api.bot.webwalk.visualize.WebWalkTerrain
import com.google.gson.Gson
import io.luna.game.model.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/**
 * Tests the images of the dashboard's map and the listing that says where tiles are on them.
 *
 * @author cbartram
 */
class DashboardMapRendererTest {

    private companion object {

        const val EMPTY = 0

        val COURTYARD = Position(3222, 3218, 0)
    }

    @TempDir
    lateinit var folder: Path

    private fun write(world: SmallWorld) = DashboardMapRenderer.write(world.table, SmallWorld.FLOORS, folder)

    private fun files() = Files.list(folder).use { files -> files.map { it.fileName.toString() }.sorted().toList() }

    /**
     * Reads the pixels of a tile the way [DashboardMapImage] says a page should find them.
     */
    private fun DashboardMapImage.tile(x: Int, y: Int): List<Int> {
        val image: BufferedImage = ImageIO.read(folder.resolve(file).toFile())
        val left = (x - minX) * scale
        val top = (maxY - y) * scale
        return image.getRGB(left, top, scale, scale, null, 0, scale).toList()
    }

    @Test
    fun `a tile is where the listing says`() {
        val image = write(SmallWorld(setOf(COURTYARD))).images.single()

        val colours = image.tile(COURTYARD.x, COURTYARD.y).distinct()
        assertEquals(1, colours.size)
        assertEquals(0xff, colours[0] ushr 24)
        assertTrue(colours[0] and 0xffffff != 0)
        for ((x, y) in listOf(3221 to 3218, 3223 to 3218, 3222 to 3217, 3222 to 3219)) {
            assertEquals(listOf(EMPTY), image.tile(x, y).distinct(), "$x, $y")
        }
    }

    @Test
    fun `an invisible floor is only drawn if it has a colour for maps`() {
        val world = SmallWorld(setOf(COURTYARD))
        fun imagesWith(mapRgb: Int): List<DashboardMapImage> {
            val floor = WebWalkTerrain.Floor(0xff00ff, -1, 0, 0, 0, 1, 0, mapRgb)
            return DashboardMapRenderer.write(world.table, listOf(floor), folder).images
        }

        val colour = imagesWith(0x646464).single().tile(COURTYARD.x, COURTYARD.y).distinct().single()
        assertEquals(0xff555555.toInt(), colour)
        assertTrue(imagesWith(-1).isEmpty())
        assertTrue(imagesWith(0xff00ff).isEmpty())
    }

    @Test
    fun `an image covers whole regions`() {
        val image = write(SmallWorld(setOf(Position(3200, 3200, 0), Position(3330, 3263, 0)))).images.single()

        assertEquals(listOf(3200, 3200, 3391, 3263), listOf(image.minX, image.minY, image.maxX, image.maxY))
        val png = ImageIO.read(folder.resolve(image.file).toFile())
        assertEquals(192 * image.scale, png.width)
        assertEquals(64 * image.scale, png.height)
    }

    @Test
    fun `every band and plane with terrain gets an image`() {
        val map = write(SmallWorld(setOf(COURTYARD, Position(3222, 3218, 2), Position(2400, 4450, 0),
                                         Position(3222, 9618, 1))))

        assertEquals(listOf("SURFACE" to 0, "SURFACE" to 2, "SPECIAL" to 0, "DUNGEONS" to 1),
                     map.images.map { it.band to it.plane })
        for (image in map.images) {
            val tiles = DashboardMapBand.valueOf(image.band).tiles
            assertTrue(image.minY in tiles && image.maxY in tiles, image.toString())
        }
    }

    @Test
    fun `walls are drawn along the side of their tile`() {
        val image = write(SmallWorld(setOf(COURTYARD), setOf(COURTYARD))).images.single()

        val (northWest, northEast, southWest, southEast) = image.tile(COURTYARD.x, COURTYARD.y)
        assertEquals(listOf(-1, -1), listOf(northWest, southWest))
        assertNotEquals(-1, northEast)
        assertNotEquals(-1, southEast)
    }

    @Test
    fun `the listing is what the page reads`() {
        val map = write(SmallWorld(setOf(COURTYARD)))

        val json = Files.readString(folder.resolve(DashboardMapRenderer.LISTING))
        assertEquals(map, Gson().fromJson(json, DashboardMap::class.java))
        assertTrue(json.contains("\"minX\":3200"), json)
    }

    @Test
    fun `new images replace the old ones under new names`() {
        val first = write(SmallWorld(setOf(COURTYARD, Position(3222, 9618, 0)))).images
        assertEquals(first, write(SmallWorld(setOf(COURTYARD, Position(3222, 9618, 0)))).images)

        val second = write(SmallWorld(setOf(COURTYARD, Position(3230, 3218, 0)))).images.single()

        assertNotEquals(first[0].file, second.file)
        assertEquals(listOf(DashboardMapRenderer.LISTING, second.file), files())
    }
}
