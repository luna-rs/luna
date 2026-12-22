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
            mapOf("PKING" to bots / 2), experience, 1, 0, 0, ties = 5 * bots, grudges = bots, friendships = 2)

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
        assertEquals(listOf(100, 20, 2), listOf(first.ties, first.grudges, first.friendships))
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
        assertEquals(listOf(TradedSnapshot(7, "Item 7", 2, 3, 30, null, null),
            TradedSnapshot(8, "Item 8", 1, 1, 500, null, null)), day.traded)
        assertEquals(listOf("bob", null), day.latest.map { it.partner })
        assertEquals(3, economy.at(end, HistorySpan.WEEK).trades)
    }

    @Test fun itemTellsItsPriceOverTimeAndWhatWasPaid() {
        val economy = economy()
        fun hour(hours: Long) = start + Duration.ofHours(hours)
        economy.priced(hour(0), mapOf(7 to 100L, 8 to 30L), 0, 0)
        economy.priced(hour(10), mapOf(7 to 130L, 8 to 30L), 0, 0)
        economy.priced(hour(30), mapOf(7 to 120L, 8 to 30L), 0, 0)
        fun trade(minute: Long, first: List<TradedStack>, second: List<TradedStack>) = economy.traded(TradeSample(
            (hour(29) + Duration.ofMinutes(minute)).toEpochMilli(), "amy", "bob", first, second))
        fun coins(amount: Long) = listOf(TradedStack(BotIndex.COINS, amount, amount))
        trade(0, listOf(TradedStack(7, 2, 260)), coins(300))
        trade(5, coins(100), listOf(TradedStack(7, 1, 130)))
        trade(65, listOf(TradedStack(7, 4, 480), TradedStack(8, 1, 30)), coins(1))
        trade(70, listOf(TradedStack(8, 1, 30)), coins(30))

        val item = economy.item(7, HistorySpan.DAY, hour(31)) { 125L }!!
        assertEquals(125L to 100L, item.price to item.before)
        assertEquals(listOf(130L, 120L, 125L), item.points.map { it.price })
        assertEquals(listOf(120L, 100L, null), listOf(item.hourAgo, item.dayAgo, item.weekAgo))
        assertEquals(100L to 130L, item.low to item.high)
        assertEquals(3 to 7L, item.trades to item.amount)
        // What was sold together with something else says nothing about its price.
        assertEquals(listOf(VolumeSnapshot(hour(29), 2, 3, 3, 400), VolumeSnapshot(hour(30), 1, 4, 0, 0)), item.volume)
        assertEquals(3, item.latest.size)
        assertNull(economy.item(9, HistorySpan.DAY, hour(31)) { 1L })
    }

    @Test fun itemThatWasTradedBeforeItsPriceWasSeenHasAPage() {
        val economy = economy()
        economy.traded(TradeSample(start.toEpochMilli(), "amy", "bob", listOf(TradedStack(7, 2, 20)), emptyList()))
        val item = economy.item(7, HistorySpan.DAY, start + Duration.ofMinutes(1)) { 10L }!!
        assertEquals(listOf(10L, 10L, 2L), listOf(item.price, item.before, item.amount))
        assertEquals(listOf(null, null), listOf(item.hourAgo, item.weekAgo))
        assertTrue(item.points.isEmpty())
    }

    @Test fun everyItemWithAPriceIsListed() {
        val economy = economy()
        assertTrue(economy.items(HistorySpan.DAY, start).items.isEmpty())
        economy.priced(start, mapOf(1 to 100L, 2 to 50L), 0, 0)
        economy.priced(start + Duration.ofHours(1), mapOf(1 to 100L, 2 to 60L), 0, 0)
        economy.traded(TradeSample((start + Duration.ofHours(1)).toEpochMilli(), "amy", null,
            listOf(TradedStack(2, 5, 300)), emptyList()))
        assertEquals(listOf(TradedSnapshot(2, "Item 2", 1, 5, 300, 60, 50), TradedSnapshot(1, "Item 1", 0, 0, 0, 100, 100)),
            economy.items(HistorySpan.DAY, start + Duration.ofHours(2)).items)
    }

    @Test fun coinsAreToldOncePerHour() {
        val economy = economy()
        for (minute in 0L..110L step 10) economy.priced(start + Duration.ofMinutes(minute), mapOf(1 to 100L), minute, 0)
        assertEquals(listOf(50L, 110L), economy.at(start + Duration.ofHours(2)).coins.map { it.coins })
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
