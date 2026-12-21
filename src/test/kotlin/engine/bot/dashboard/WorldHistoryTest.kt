package engine.bot.dashboard

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.appendText
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Tests what is kept about the last days, and that it survives a restart.
 *
 * @author cbartram
 */
class WorldHistoryTest {

    @TempDir lateinit var folder: Path

    private val start: Instant = Instant.parse("2026-12-18T12:00:00Z")

    private fun sample(minute: Long, bots: Int = 10, experience: Long = 100, started: Instant = start) =
        HistorySample((start + Duration.ofMinutes(minute)).toEpochMilli(), started.toEpochMilli(), 60, bots, 12, 1,
            mapOf("PKING" to bots / 2), experience, 1, 0, 0)

    private fun economy() = EconomyHistory(folder) { "Item $it" }

    private fun EconomyHistory.at(time: Instant, span: HistorySpan = HistorySpan.DAY) = snapshot(span, time, emptyList())

    @Test fun stepsSumUpTheirMinutes() {
        val history = WorldHistory(folder)
        listOf(sample(0, 10), sample(1, 20, 300), sample(6, 7)).forEach(history::add)
        val snapshot = history.snapshot(HistorySpan.DAY, start + Duration.ofMinutes(7))
        assertEquals(300 to 288, snapshot.seconds to snapshot.places)
        assertEquals(listOf(286, 287), snapshot.steps.map { it.step })
        val first = snapshot.steps.first()
        assertEquals(15.0 to mapOf("PKING" to 7.5), first.bots to first.activities)
        assertEquals(listOf(120, 60), snapshot.steps.map { it.seconds })
        assertEquals(12_000L to 2, first.hourlyExperience to first.deaths)
        assertEquals(listOf(start), snapshot.starts)
    }

    @Test fun historyOutlivesARestartAndABrokenLine() {
        WorldHistory(folder).add(sample(0))
        folder.listDirectoryEntries().single().appendText("{\"time\": 17976")
        val second = WorldHistory(folder)
        val restarted = start + Duration.ofMinutes(3)
        second.load(restarted)
        second.add(sample(4, started = restarted))

        val third = WorldHistory(folder)
        third.load(start + Duration.ofMinutes(5))
        val snapshot = third.snapshot(HistorySpan.WEEK, start + Duration.ofMinutes(5))
        assertEquals(2, snapshot.steps.single().deaths)
        assertEquals(listOf(start, restarted), snapshot.starts)
    }

    @Test fun folderThatDisappearsIsMadeAgain() {
        val inner = folder.resolve("history")
        val history = WorldHistory(inner)
        history.add(sample(0))
        assertTrue(inner.toFile().deleteRecursively())
        history.add(sample(1))
        assertEquals(1, inner.listDirectoryEntries().size)
    }

    @Test fun oldDaysAreDeleted() {
        val history = WorldHistory(folder)
        history.add(sample(0))
        history.add(sample(9 * 24 * 60))
        assertEquals(listOf("world-2026-12-27.jsonl"), folder.listDirectoryEntries().map { it.name })
        assertEquals(1, history.snapshot(HistorySpan.WEEK, start + Duration.ofDays(9)).steps.size)
    }

    @Test fun moversCompareWithTheStartOfTheTime() {
        val economy = economy()
        economy.priced(start, mapOf(1 to 100L, 2 to 100L, 3 to 100L, 4 to 5L), 10, 20)
        economy.priced(start + Duration.ofHours(1), mapOf(1 to 150L, 2 to 50L, 3 to 100L, 4 to 9L), 11, 21)
        val reloaded = economy().also { it.load(start + Duration.ofHours(2)) }
        for (history in listOf(economy, reloaded)) {
            val snapshot = history.at(start + Duration.ofHours(2))
            assertEquals(listOf(Triple(1, 100L, 150L)), snapshot.risen.map { Triple(it.id, it.before, it.price) })
            assertEquals(listOf(2), snapshot.fallen.map { it.id }, "Cheap items or unchanged ones are listed.")
            assertEquals(listOf(100L, 150L), snapshot.risen.single().points.map { it.price })
            assertEquals(listOf(10L, 11L), snapshot.coins.map { it.coins })
        }
        // A day later the change is older than the time that is asked for.
        assertTrue(economy.at(start + Duration.ofHours(26)).risen.isEmpty())
        assertEquals(1, economy.at(start + Duration.ofHours(26), HistorySpan.WEEK).risen.size)
    }

    @Test fun pricesOfDeletedDaysAreStillKnown() {
        val economy = economy()
        for (day in 0L..12L) {
            economy.priced(start + Duration.ofDays(day), mapOf(1 to 100L, 2 to 100L + day), 0, 0)
        }
        val end = start + Duration.ofDays(12)
        val week = economy.at(end, HistorySpan.WEEK)
        assertEquals(listOf(2), week.risen.map { it.id })
        assertEquals(week.risen, economy().also { it.load(end) }.at(end, HistorySpan.WEEK).risen)
        assertTrue(Files.list(folder).use { it.count() } <= DayFiles.KEPT_DAYS + 1)
    }

    @Test fun tradesAreCountedByItem() {
        val economy = economy()
        fun trade(hour: Long, partner: String?, vararg given: TradedStack) = economy.traded(TradeSample(
            (start + Duration.ofHours(hour)).toEpochMilli(), "amy", partner, given.toList(),
            listOf(TradedStack(BotIndex.COINS, 90, 90))))
        trade(0, "bob", TradedStack(7, 5, 50))
        trade(30, null, TradedStack(7, 1, 10), TradedStack(8, 1, 500))
        trade(31, "bob", TradedStack(7, 2, 20))

        val end = start + Duration.ofHours(32)
        val day = economy().also { it.load(end) }.at(end)
        assertEquals(2, day.trades)
        assertEquals(listOf(TradedSnapshot(7, "Item 7", 2, 3, 30), TradedSnapshot(8, "Item 8", 1, 1, 500)), day.traded)
        assertEquals(listOf("bob", null), day.latest.map { it.partner })
        assertEquals(3, economy.at(end, HistorySpan.WEEK).trades)
    }

    @Test fun wealthIsSpreadOverBands() {
        val spread = WealthSpread.of((listOf(0L, 999L, 1_000L) + List(6) { 5_000L } + 200_000_000L)
            .mapIndexed { index, wealth -> indexed("bot $index", wealth = wealth) })
        assertEquals(listOf(2, 1, 6), spread.bands.take(3).map { it.bots })
        assertEquals(10, spread.bands.sumOf { it.bots })
        assertEquals(5_000L, spread.median)
        assertEquals(1.0, spread.richestShare)
        assertEquals(0L, WealthSpread.of(emptyList()).median)
    }
}
