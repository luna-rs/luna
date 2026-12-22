package engine.spawn

import com.google.common.collect.ImmutableList
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import engine.bot.coordinator.skill.ScriptFixtures
import io.luna.game.model.def.NpcCombatDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.mob.NpcAggressionProfile.NpcAggressionPolicy
import io.luna.util.parser.impl.NpcCombatDefinitionFileParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks how long world spawns stay dead and which of them attack on sight, from the shipped files.
 *
 * @author cbartram
 */
class NpcRespawnAndAggressionDataTest {

    companion object {

        /** The last ids of the repository, which the cache does not use. */
        private val TYPED = NpcDefinition.SIZE - 1
        private val UNTYPED = NpcDefinition.SIZE - 2

        private fun entries(file: String): List<JsonObject> = Files.newBufferedReader(Path.of(file)).use { reader ->
            JsonParser.parseReader(reader).asJsonArray.map { it.asJsonObject }
        }

        private val types: Map<Int, NpcCombatDefinition> by lazy {
            val parser = NpcCombatDefinitionFileParser()
            entries("data/game/def/npcs/npc_combat.jsonc").map { parser.convert(it) }.associateBy { it.id() }
        }

        private val spawns: Map<Int, List<JsonObject>> by lazy {
            entries("data/game/world/npc_spawns.jsonc").filter { it.has("id") }.groupBy { it["id"].asInt }
        }

        /** The times the world spawns of a type stay dead. */
        private fun times(id: Int): Set<Int> = spawns.getValue(id).map {
            PersistentNpc.respawnTicks(it["respawn_ticks"]?.asInt, types[id]?.respawnTime ?: -1)
        }.toSet()
    }

    @Test
    fun theSpawnComesBeforeTheTypeAndTheTypeBeforeTheDefault() {
        assertEquals(12, PersistentNpc.respawnTicks(12, 35))
        assertEquals(35, PersistentNpc.respawnTicks(null, 35))
        assertEquals(50, PersistentNpc.respawnTicks(null, -1))
    }

    @Test
    fun aLoadedSpawnTakesTheTimeOfItsType() {
        ScriptFixtures.initialize()
        for (id in listOf(TYPED, UNTYPED)) {
            if (NpcDefinition.ALL.get(id).isEmpty) {
                NpcDefinition.ALL.storeDefinition(NpcDefinition(id, "Fixture", "", 1, -1, -1, -1, -1, -1, 32,
                    ImmutableList.of(), false, 1, null))
            }
        }
        if (NpcCombatDefinition.ALL.get(TYPED).isEmpty) {
            val goblin = entries("data/game/def/npcs/npc_combat.jsonc").first { it["id"].asInt == 100 }
            goblin.addProperty("id", TYPED)
            NpcCombatDefinition.ALL.storeDefinition(NpcCombatDefinitionFileParser().convert(goblin))
        }
        fun ticks(id: Int, own: String = "") = NpcSpawnFileParser().convert(JsonParser.parseString(
            """{"id": $id, "position": {"x": 3200, "y": 3200, "z": 0}$own}""").asJsonObject).let {
            it.onSpawn()
            it.respawnTicks
        }
        assertEquals(35, ticks(TYPED))
        assertEquals(12, ticks(TYPED, ", \"respawn_ticks\": 12"))
        assertEquals(50, ticks(UNTYPED))
    }

    @ParameterizedTest
    @CsvSource("100, 35", "41, 25", "3340, 16", "50, 16", "1, 25", "44, 25", "117, 30", "92, 60", "1106, 50")
    fun monstersReturnAfterTheOldSchoolTime(id: Int, ticks: Int) = assertEquals(setOf(ticks), times(id))

    @Test
    fun aSpawnKeepsItsOwnTime() = assertEquals(setOf(9), times(1826), "the hole in the wall")

    @Test
    fun npcsWithoutAKnownTimeStayDeadForFiftyTicks() {
        assertEquals(setOf(50), times(105), "a bear of level 21")
        assertEquals(setOf(50), times(2440), "a door support, whose type has -1")
        assertEquals(setOf(50), times(1266), "a disguised rock crab, which has no combat definition")
    }

    @ParameterizedTest
    @ValueSource(ints = [90, 91, 92, 93, 103, 73, 74, 75, 142, 95, 143, 87, 977, 109, 190, 133, 195, 2455, 1973])
    fun monstersThatAttackOnSight(id: Int) {
        val aggression = types.getValue(id).aggression
        assertEquals(NpcAggressionPolicy.COMBAT_LEVEL, aggression.policy)
        assertEquals(10, aggression.toleranceMinutes)
        assertTrue(spawns.getValue(id).isNotEmpty())
    }

    @ParameterizedTest
    @ValueSource(ints = [1593, 1594, 183, 489, 86, 950, 188, 189])
    fun monstersThatLeavePlayersAlone(id: Int) = assertNull(types.getValue(id).aggression)
}
