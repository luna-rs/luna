package api.bot.webwalk

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds the 377 cache that the data-generation tests read.
 *
 * GitHub Actions requires all six files. Local runs skip cache-backed tests if any file is missing.
 *
 * @author lare96
 */
object TestCache {

    /** The directory that [io.luna.game.cache.Cache] opens. */
    private val directory = Path.of("data/game/cache")

    /** The files of the supported 377 cache. */
    private val files = listOf("main_file_cache.dat") + (0..4).map { "main_file_cache.idx$it" }

    /**
     * Requires the whole cache for these tests, failing in CI and skipping locally when a store is missing.
     */
    fun require377() {
        val missing = files.map { directory.resolve(it) }.filterNot(Files::isRegularFile)
        val message = "Missing 377 cache files: $missing. Install the cache in data/game/cache. " +
                "The Install 377 cache step in .github/workflows/gradle.yml identifies the archive."
        if (System.getenv("LUNA_REQUIRE_377_CACHE") == "true") {
            assertTrue(missing.isEmpty(), message)
        } else {
            assumeTrue(missing.isEmpty(), message)
        }
    }
}
