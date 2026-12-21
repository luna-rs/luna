package engine.bot.dashboard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * Tests [ServerResources].
 *
 * @author cbartram
 */
class ServerResourcesTest {

    @TempDir
    lateinit var cgroup: Path

    private val resources by lazy { ServerResources(cgroup) }

    private fun write(file: String, text: String) = Files.writeString(cgroup.resolve(file), text)

    @Test fun cachedFilesDoNotCountAsUsed() {
        write("memory.current", "5411774464\n")
        write("memory.max", "6442450944\n")
        write("memory.stat", "anon 5272952832\nfile 118919168\ninactive_anon 7\ninactive_file 118468608\nactive_file 425984\n")

        assertEquals(MemoryUse(5293305856, 6442450944), resources.container())
    }

    @Test fun containerWithoutALimitMayUseTheWholeMachine() {
        write("memory.current", "1000\n")
        write("memory.max", "max\n")
        write("memory.stat", "inactive_file 100\n")

        val use = resources.container()!!

        assertEquals(900, use.used)
        assertTrue(use.limit > 100L * 1024 * 1024, "${use.limit}")
    }

    @Test fun nothingIsKnownOutsideOfAContainer() {
        assertNull(resources.container())
    }

    @Test fun unknownContentsAreNoFailure() {
        write("memory.current", "\n")
        write("memory.max", "\n")
        write("memory.stat", "")
        assertNull(resources.container())

        write("memory.current", "1000\n")
        assertEquals(1000, resources.container()!!.used)
    }

    @Test fun processUsesItsHeapAndProcessor() {
        val heap = resources.heap()

        assertTrue(heap.used in 1..heap.limit, "$heap")
        assertTrue(resources.cpuNanos() > 0)
        assertTrue(resources.cores > 0)
    }
}
