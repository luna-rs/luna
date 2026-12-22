package engine.spawn

import api.bot.webwalk.TestCache
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import game.npc.spawn.ferries.Ferryman
import io.luna.game.model.collision.CollisionFlag
import io.luna.util.parser.impl.ImportedNpcs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the NPCs that the map importer added against the installed cache, and where they stand. A cache of another import
 * has other NPCs under their numbers, so a failure here can mean that the number files and the cache do not belong together.
 *
 * @author cbartram
 */
class ImportedNpcsTest {

    /**
     * A spawn of the data file in one of the squares that the importer added or replaced.
     */
    private data class Spawn(val id: Int, val x: Int, val y: Int, val z: Int, val still: Boolean, val flies: Boolean)

    companion object {

        private const val SOLID = CollisionFlag.LOC or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_WALK

        /**
         * Those whose own place is part of a counter, a stage, a boat or a cell: bankers, orators, the auction and its
         * slaves, and a few people who sit, lie or stand on something. They never leave it.
         */
        private val ON_FURNITURE = listOf(2038, 7960, 9718, 9719, 8323, 8324, 9746, 9725, 9726, 7994, 7985, 1616, 2035, 9202, 10583)

        private fun read(path: String) =
            Files.newBufferedReader(Path.of(path)).use { JsonParser.parseReader(it) }.asJsonArray.map { it.asJsonObject }

        private val spawns: List<Spawn> by lazy {
            read("data/game/world/npc_spawns.jsonc").map {
                val at = it.getAsJsonObject("position")
                Spawn(ImportedNpcs.idOf(it), at["x"].asInt, at["y"].asInt, at["z"].asInt, !it.has("wander"),
                      it.has("route_strategy") && it["route_strategy"].asString == "BLOCKED")
            }
        }

        private val fights: List<JsonObject> by lazy {
            read("data/game/def/npcs/npc_combat.jsonc").filter { it.has("old_school_id") }
        }

        /**
         * The squares with imported NPCs, and those of the ferry landings.
         */
        private val squares: Set<Pair<Int, Int>> by lazy {
            val imported = ImportedNpcs.all().values.toSet()
            spawns.filter { it.id in imported }.map { it.x / 64 to it.y / 64 }.toSet() +
                Ferryman.values().map { it.landing.x / 64 to it.landing.y / 64 }
        }

        private val map: NewerMap by lazy { NewerMap(squares) }
    }

    @Test
    fun numbersBelongToTheNpcsOfTheList() {
        TestCache.require377()
        val listed = Files.readAllLines(Path.of("data/tools/maps/npcs.txt")).filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(listed.size, ImportedNpcs.all().size)
        for (line in listed) {
            val (words, name) = line.split("  # ")
            val definition = map.npcs[ImportedNpcs.npc(words.split(" ")[0].toInt())]
            assertEquals(name, definition.name, line)
            assertTrue(definition.actions.none { it == "Collect" || it == "Enchant" }, line)
        }
    }

    @Test
    fun everyoneWhoCanBeAttackedHasAFight() {
        TestCache.require377()
        val fighters = fights.map { ImportedNpcs.idOf(it) }
        assertEquals(fighters.size, fighters.toSet().size)
        assertEquals(ImportedNpcs.all().values.filter { "Attack" in map.npcs[it].actions }.toSet(), fighters.toSet())

        // Finding the number of an animation fails if it was not imported.
        for (fight in fights) {
            for (use in listOf("attack_animation", "defence_animation", "death_animation")) {
                assertTrue(ImportedNpcs.animation(fight[use].asInt) > 0, "$use of $fight")
            }
        }
    }

    @Test
    fun nobodyStandsInAWallOnWaterOrInSomebodyElse() {
        TestCache.require377()
        val furniture = ON_FURNITURE.map { ImportedNpcs.npc(it) }.toSet()
        val imported = ImportedNpcs.all().values.toSet()
        val problems = ArrayList<String>()
        val taken = HashMap<Triple<Int, Int, Int>, Spawn>()
        // Imported NPCs come last, so that they are the ones to blame for a tile that is taken.
        for (spawn in spawns.filter { it.x / 64 to it.y / 64 in squares }.sortedBy { it.id in imported }) {
            val definition = map.npcs[spawn.id]
            val name = "${definition.name} ${spawn.id} at ${spawn.x}, ${spawn.y}, ${spawn.z}"
            if (definition.name == "Fishing spot") {
                if (!map.isWater(spawn.x, spawn.y, spawn.z)) problems += "$name is not in the water"
                continue
            }
            for (x in spawn.x until spawn.x + definition.size) {
                for (y in spawn.y until spawn.y + definition.size) {
                    val flags = map.flags(x, y, spawn.z)
                    val free = when {
                        spawn.id in furniture -> spawn.still
                        spawn.flies -> flags and CollisionFlag.LOC == 0
                        else -> flags and SOLID == 0 && !map.isWater(x, y, spawn.z)
                    }
                    if (!free) problems += "$name stands in something"
                    val other = taken.put(Triple(x, y, spawn.z), spawn)
                    if (other != null && spawn.id in imported) problems += "$name stands in ${map.npcs[other.id].name}"
                }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun ferriesLandOnDryGround() {
        TestCache.require377()
        for (ferryman in Ferryman.values()) {
            val at = ferryman.landing
            assertEquals(0, map.flags(at.x, at.y, at.z) and SOLID, "$ferryman")
            assertTrue(!map.isWater(at.x, at.y, at.z), "$ferryman")
        }
    }
}
