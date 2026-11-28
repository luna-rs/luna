package api.bot.webwalk

import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds the 377 cache that the data-generation tests read.
 *
 * The cache is not committed, so the tests that need it fail loudly when it is absent instead of skipping the checks
 * that use it.
 */
object TestCache {

    /** The directory that [io.luna.game.cache.Cache] opens. */
    private val directory = Path.of("data/game/cache")

    /** The files of the supported 377 cache. */
    private val files = listOf("main_file_cache.dat") + (0..4).map { "main_file_cache.idx$it" }

    /**
     * Fails unless every file of the 377 cache is present.
     */
    fun require377() {
        val missing = files.map { directory.resolve(it) }.filterNot(Files::isRegularFile)
        assertTrue(missing.isEmpty(), "The 377 cache is required to check the generated data, but these files are " +
                "missing: $missing. Install it in data/game/cache; the Install 377 cache step in " +
                ".github/workflows/gradle.yml shows the archive that CI uses.")
    }
}
