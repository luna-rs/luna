package game.obj.crossings

import api.bot.webwalk.TestCache
import com.google.common.collect.ImmutableList
import com.google.gson.JsonParser
import io.luna.game.cache.Cache
import io.luna.game.cache.codec.MapDecoder
import io.luna.game.cache.codec.ObjectDefinitionDecoder
import io.luna.game.model.def.GameObjectDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the numbers that the map importer wrote against the cache. A cache of another import has other objects under
 * them, so a failure here means that the number files and the installed cache do not belong together.
 *
 * @author cbartram
 */
class ImportedObjectsTest {

    @Test
    fun doorsAndCrossingsHaveTheirNumbersInTheCache() {
        TestCache.require377()
        val cache = Cache()
        cache.open()
        cache.runDecoders(null, MapDecoder())
        cache.waitForDecoders()
        // The shared repository of definitions may already be locked by another test.
        val decoded = ImmutableList.builder<GameObjectDefinition>()
        ObjectDefinitionDecoder().decode(cache, decoded)
        val definitions = decoded.build()
        val placed = cache.mapIndexTable.objectSet.map { it.objectId }.toSet()
        cache.close()

        for (file in listOf("imported_doors.json", "imported_double_doors.json")) {
            val doors = Files.newBufferedReader(Path.of("data/game/world/doors", file)).use {
                JsonParser.parseReader(it).asJsonArray
            }
            assertTrue(doors.size() > 0)
            for (door in doors.map { it.asJsonObject }) {
                val closed = definitions[door.get("closed").asInt]
                val open = definitions[door.get("open").asInt]
                assertTrue("Open" in closed.actions, "${closed.id()} in $file cannot be opened")
                assertTrue("Close" in open.actions, "${open.id()} in $file cannot be closed")
                assertEquals(closed.name, open.name)
                assertTrue(closed.id() in placed, "${closed.id()} in $file is not on the map")
            }
        }

        for (crossing in AreaCrossing.values()) {
            for (id in crossing.ids) {
                val definition = definitions[id]
                assertTrue(id in placed, "$id of $crossing is not on the map")
                assertTrue(crossing == AreaCrossing.CASTLE_DRAKAN_GATES || definition.actions[crossing.option - 1] != "null",
                           "$id of $crossing cannot be clicked")
            }
        }
        assertEquals(listOf("Pass"), definitions[ImportedObjects.number(57723)].actions.filter { it != "null" })
        assertEquals("City Gate", definitions[ImportedObjects.number(36522)].name)
    }
}
