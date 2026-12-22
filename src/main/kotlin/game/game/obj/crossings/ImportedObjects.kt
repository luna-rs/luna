package game.obj.crossings

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path

/**
 * The numbers that the objects of the imported areas have in the cache.
 *
 * The map importer gives them numbers after the last 377 one, which change whenever its list of areas does. It writes
 * them to a file by their Old School number, so scripts name objects by that.
 *
 * @author cbartram
 */
object ImportedObjects {

    private val FILE = Path.of("data", "game", "world", "imported_objects.json")

    /**
     * The numbers in the cache by Old School number.
     */
    val all: Map<Int, Int> by lazy {
        Files.newBufferedReader(FILE).use { reader ->
            JsonParser.parseReader(reader).asJsonObject.entrySet().associate { it.key.toInt() to it.value.asInt }
        }
    }

    /**
     * Returns the number in the cache of the Old School object [id].
     */
    fun number(id: Int): Int = requireNotNull(all[id]) {
        "Object $id is not in $FILE. Add it to SCRIPTED in data/tools/maps/areas.py and run the importer."
    }
}
