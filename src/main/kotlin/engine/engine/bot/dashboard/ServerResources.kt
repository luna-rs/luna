package engine.bot.dashboard

import com.sun.management.OperatingSystemMXBean
import java.io.IOException
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads what the server's process and its container use.
 *
 * @param cgroup The folder where Linux shows a container its own control group (version 2). It does not have to exist.
 * @author cbartram
 */
class ServerResources(private val cgroup: Path = Path.of("/sys/fs/cgroup")) {

    private val system = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean::class.java)

    /**
     * How many processor cores the process may use, which follows the limit of its container if there is one.
     */
    val cores: Int get() = Runtime.getRuntime().availableProcessors()

    /**
     * How many nanoseconds all cores together have worked for the process since it started.
     */
    fun cpuNanos(): Long = system.processCpuTime

    /**
     * What the Java heap holds, with what the garbage collector has yet to free.
     */
    fun heap(): MemoryUse = Runtime.getRuntime().run { MemoryUse(totalMemory() - freeMemory(), maxMemory()) }

    /**
     * What the container uses, or `null` outside of one. Files that the kernel only caches do not count, because it
     * drops them when memory runs out. Kubernetes calls the rest the working set, and `kubectl top` shows it.
     *
     * The limit is the memory of the machine when the container has none of its own.
     */
    fun container(): MemoryUse? = try {
        val cached = Files.readAllLines(cgroup.resolve("memory.stat"))
            .firstNotNullOfOrNull { line -> line.removePrefix("inactive_file ").toLongOrNull() } ?: 0
        number("memory.current")?.let {
            MemoryUse(maxOf(0, it - cached), number("memory.max") ?: system.totalMemorySize)
        }
    } catch (e: IOException) {
        null
    }

    /**
     * Reads a file that holds one number, or the word `max` for none.
     */
    private fun number(file: String): Long? = Files.readString(cgroup.resolve(file)).trim().toLongOrNull()
}

/**
 * An amount of memory out of the most there can be, in bytes.
 *
 * @author cbartram
 */
data class MemoryUse(val used: Long, val limit: Long)
