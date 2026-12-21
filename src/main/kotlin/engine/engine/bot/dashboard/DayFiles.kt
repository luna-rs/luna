package engine.bot.dashboard

import com.google.gson.Gson
import org.apache.logging.log4j.LogManager
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Keeps records on the disk for a few days, one line of JSON for each, in one file for each day in UTC.
 *
 * Records are only added, so a server that is killed loses at most the last one. A file is deleted once all of it is
 * older than [KEPT_DAYS]. One thread at a time.
 *
 * @param folder The folder for the files, which is made when the first record is written.
 * @param name What the names of the files start with.
 * @param type The class of the records.
 * @author cbartram
 */
internal class DayFiles<T : Any>(private val folder: Path, private val name: String, private val type: Class<T>) {

    companion object {
        private val logger = LogManager.getLogger(DayFiles::class.java)

        private val GSON = Gson()

        /**
         * How many days records are kept for.
         */
        const val KEPT_DAYS = 7L

        fun dayOf(time: Long): LocalDate = LocalDate.ofInstant(Instant.ofEpochMilli(time), ZoneOffset.UTC)
    }

    /**
     * The day of the last record that was written by this instance.
     */
    private var day: LocalDate? = null

    /**
     * Whether a record could not be written, so that it is logged once.
     */
    private var failed = false

    /**
     * Reads every record that is kept, with the oldest first. A line that cannot be read is left out.
     */
    fun read(now: Long): List<T> {
        val oldest = dayOf(now).minusDays(KEPT_DAYS)
        return files().filterKeys { it >= oldest }.toSortedMap().values.flatMap { file ->
            try {
                Files.readAllLines(file).mapNotNull(::parse)
            } catch (e: IOException) {
                logger.warn("{} is missing in the history of the bot dashboard.", file, e)
                emptyList()
            }
        }
    }

    /**
     * Adds a record from a moment in epoch milliseconds. Never throws, since the history is not worth stopping for.
     */
    fun add(time: Long, record: T) {
        val today = dayOf(time)
        try {
            // The last line may have been cut off when the server was killed, so the first one starts on its own.
            val start = if (day == null) "\n" else ""
            Files.createDirectories(folder)
            if (day != today) {
                files().filterKeys { it < today.minusDays(KEPT_DAYS) }.values.forEach(Files::deleteIfExists)
            }
            Files.writeString(folder.resolve("$name-$today.jsonl"), "$start${GSON.toJson(record)}\n", CREATE, APPEND)
            day = today
        } catch (e: IOException) {
            if (!failed) logger.warn("The history of the bot dashboard cannot be written to {}.", folder, e)
            failed = true
        }
    }

    private fun parse(line: String): T? = try {
        if (line.isBlank()) null else GSON.fromJson(line, type)
    } catch (e: RuntimeException) {
        null
    }

    /**
     * The files by their day.
     */
    private fun files(): Map<LocalDate, Path> {
        if (!Files.isDirectory(folder)) return emptyMap()
        val pattern = Regex("${Regex.escape(name)}-(\\d{4}-\\d{2}-\\d{2})\\.jsonl")
        return Files.list(folder).use { files ->
            files.toList().mapNotNull { file ->
                pattern.matchEntire(file.fileName.toString())?.let { LocalDate.parse(it.groupValues[1]) to file }
            }.toMap()
        }
    }
}
