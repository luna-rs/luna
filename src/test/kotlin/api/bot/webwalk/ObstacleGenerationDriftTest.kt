package api.bot.webwalk

import api.bot.webwalk.generate.WebWalkDoorGenerator
import api.bot.webwalk.generate.WebWalkWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the whole of `obstacles.jsonc`, not only the doors of one area.
 *
 * The server regenerates `obstacles.jsonc` every time that it starts, and the file is not committed. This test pins the
 * body that the committed door files and the 377 cache generate, so a change to either, or to the generator, fails
 * until the snapshot is deliberately refreshed. The body is compared without the [WebWalkWriter.header].
 *
 * A missing cache fails the test instead of skipping it, so CI cannot silently lose this coverage.
 *
 * @author lare96
 */
class ObstacleGenerationDriftTest {

    /** The committed door files. */
    private val doorDirectory = Path.of("data/game/world/doors")

    /** The checked-in snapshot of the generated body. */
    private val snapshot = Path.of("src/test/resources/api/bot/webwalk/obstacles.jsonc")

    @Test
    fun wholeWorldDoorCrossingsMatchTheCheckedInSnapshot() {
        TestCache.require377()
        val doors = WebWalkDoorGenerator.readDoors(doorDirectory)
        val table = WebWalkDoorGenerator.loadMap()
        val singles = doors.filter { it.swing == WebWalkDoorGenerator.Swing.SINGLE }.map { it.closed }.toSet()
        val (obstacles, _) = WebWalkDoorGenerator.generate(
            table, doors.associate { it.closed to it.type }, doors, singles
        )
        val generated = WebWalkWriter.obstacles(obstacles)

        assertEquals(WebWalkDoorGenerator.generate(doorDirectory, table).obstacles, generated,
            "The whole-world generation and the door file generation disagree.")

        assertEquals(doors.map { it.closed }.toSet(), obstacles.mapNotNull { it.objectId }.toSet(),
            "Every door in the door files must generate an obstacle, and no other id may.")

        if (!Files.isRegularFile(snapshot)) {
            Files.createDirectories(snapshot.parent)
            Files.writeString(snapshot, generated)
            fail<Unit>("Created a new obstacles snapshot at $snapshot. Review it, then run the test again.")
        }
        val expected = Files.readString(snapshot)
        if (expected != generated) {
            fail<Unit>(difference(expected, generated))
        }
    }

    /**
     * Describes where the generated body first differs from the snapshot.
     */
    private fun difference(expected: String, actual: String): String {
        val expectedLines = expected.split('\n')
        val actualLines = actual.split('\n')
        for (index in 0 until minOf(expectedLines.size, actualLines.size)) {
            if (expectedLines[index] != actualLines[index]) {
                return "Generated obstacles drifted from $snapshot at line ${index + 1}.\n" +
                        "Expected: ${expectedLines[index]}\n" +
                        "Actual:   ${actualLines[index]}\n" +
                        "If the change is intended, delete the snapshot and run the test again to regenerate it."
            }
        }
        return "Generated obstacles drifted from $snapshot: expected ${expectedLines.size} lines but generated " +
                "${actualLines.size}. If the change is intended, delete the snapshot and run the test again to " +
                "regenerate it."
    }
}
