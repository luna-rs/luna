package engine.spawn

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks where the shipped world spawns stand around Lumbridge and Falador.
 *
 * @author cbartram
 */
class NpcSpawnPlacementTest {

    companion object {

        private data class Spawn(val id: Int, val x: Int, val y: Int, val z: Int)

        private val COWS = setOf(81, 397, 1766, 1767, 1768)
        private val CHICKENS = setOf(41, 1017)
        private val GOBLINS = (1769..1776).toSet() + setOf(100, 101, 444, 445)
        private val WALL_GUARDS = setOf(3232, 3233)
        private val NARDAH_VILLAGERS = setOf(3032, 3033)

        private val KINDS = mapOf("COWS" to COWS, "CHICKENS" to CHICKENS, "GOBLINS" to GOBLINS,
            "GIANT_RATS" to setOf(86, 87), "WALL_GUARDS" to WALL_GUARDS)

        private fun JsonObject.spawn(): Spawn {
            val position = getAsJsonObject("position")
            return Spawn(this["id"].asInt, position["x"].asInt, position["y"].asInt, position["z"].asInt)
        }

        private val spawns: List<Spawn> by lazy {
            Files.newBufferedReader(Path.of("data/game/world/npc_spawns.jsonc")).use { reader ->
                JsonParser.parseReader(reader).asJsonArray.map { it.asJsonObject }.filter { it.has("id") }
                    .map { it.spawn() }
            }
        }

        private fun count(ids: Set<Int>, x: IntRange, y: IntRange, z: Int = 0) =
            spawns.count { it.id in ids && it.x in x && it.y in y && it.z == z }
    }

    @ParameterizedTest
    @CsvSource(
        "COWS, 3153, 3212, 3309, 3345, 0, 47",
        "COWS, 3240, 3265, 3253, 3298, 0, 31",
        "CHICKENS, 3225, 3236, 3287, 3301, 0, 13",
        "GOBLINS, 3136, 3199, 3264, 3327, 0, 51",
        "GOBLINS, 3234, 3265, 3215, 3260, 0, 50",
        "GIANT_RATS, 3136, 3263, 3136, 3199, 0, 23",
        "WALL_GUARDS, 3008, 3071, 3328, 3391, 1, 9")
    fun areasHoldAboutAsManyMonstersAsOldSchool(kind: String, x1: Int, x2: Int, y1: Int, y2: Int, z: Int, least: Int) {
        val found = count(KINDS.getValue(kind), x1..x2, y1..y2, z)
        assertTrue(found >= least, "$kind: $found, expected at least $least")
    }

    @Test
    fun nardahVillagersLiveInNardah() {
        val villagers = spawns.filter { it.id in NARDAH_VILLAGERS }
        assertEquals(2, villagers.size)
        assertTrue(villagers.all { it.x in 3392..3455 && it.y in 2880..2943 }, "$villagers")
    }

    @Test
    fun plantedGroundHoldsNoAnimals() {
        assertEquals(0, count(COWS, 3193..3213, 3283..3301), "the cabbage field west of Lumbridge")
        assertEquals(0, count(CHICKENS, 3168..3187, 3288..3308), "the yard beside the mill")
    }
}
