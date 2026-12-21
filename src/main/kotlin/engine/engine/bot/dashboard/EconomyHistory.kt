package engine.bot.dashboard

import api.bot.isRealBot
import com.google.common.collect.ImmutableList
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import org.apache.logging.log4j.LogManager
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * How prices moved in the last days and what bots traded. It outlives a restart. Safe to call from any thread, but every
 * call can wait for the disk, so never call it from the game thread, except for [traded].
 *
 * @param folder The folder for the files.
 * @param nameOf Finds the name of an item.
 * @author cbartram
 */
internal class EconomyHistory(folder: Path, private val nameOf: (Int) -> String = ::itemName) {

    companion object {

        /**
         * How many items are listed whose price rose the most, and how many whose price fell the most.
         */
        const val MOST_MOVERS = 12

        /**
         * How many of the most traded items are listed.
         */
        const val MOST_TRADED = 20

        /**
         * How many of the last trades are listed.
         */
        const val LATEST_TRADES = 40

        /**
         * The least price of an item among the movers. One coin more is a leap for anything cheaper.
         */
        const val LEAST_PRICE = 20L

        /**
         * Where the bands of [WealthSpread] begin.
         */
        val WEALTH_BANDS = listOf(0L, 1_000L, 3_000L, 10_000L, 30_000L, 100_000L, 300_000L, 1_000_000L, 3_000_000L,
            10_000_000L, 30_000_000L, 100_000_000L)

        private fun itemName(id: Int) =
            if (ItemDefinition.isIdValid(id)) ItemDefinition.ALL.retrieve(id).name else "Item $id"
    }

    private val priceFiles = DayFiles(folder, "prices", PriceSample::class.java)

    private val tradeFiles = DayFiles(folder, "trades", TradeSample::class.java)

    private val prices = ArrayDeque<PriceSample>()

    private val trades = ArrayDeque<TradeSample>()

    /**
     * The last price of each item, by its id.
     */
    private val known = HashMap<Int, Long>()

    /**
     * Reads what earlier runs of the server wrote. Call it once, before anything else.
     */
    @Synchronized
    fun load(now: Instant) {
        prices += priceFiles.read(now.toEpochMilli())
        trades += tradeFiles.read(now.toEpochMilli())
        prices.forEach { known += it.prices }
    }

    /**
     * Takes in what every item costs now. Only the prices that changed are written, except for the first time on a day,
     * so that older days can be deleted.
     */
    @Synchronized
    fun priced(now: Instant, current: Map<Int, Long>, coins: Long, wealth: Long) {
        val time = now.toEpochMilli()
        val newDay = prices.isEmpty() || DayFiles.dayOf(prices.last().time) != DayFiles.dayOf(time)
        val changed = if (newDay) current else current.filter { (id, price) -> known[id] != price }
        known += current
        val sample = PriceSample(time, coins, wealth, changed)
        priceFiles.add(time, sample)
        prices += sample
        val oldest = oldest(time)
        // The first one that is kept needs the prices of those before it.
        while (prices.size > 1 && prices.first().time < oldest) {
            val gone = prices.removeFirst()
            val first = prices.removeFirst()
            prices.addFirst(PriceSample(first.time, first.coins, first.wealth, gone.prices + first.prices))
        }
    }

    @Synchronized
    fun traded(trade: TradeSample) {
        tradeFiles.add(trade.time, trade)
        trades += trade
        while (trades.first().time < oldest(trade.time)) trades.removeFirst()
    }

    private fun oldest(now: Long) = now - Duration.ofDays(DayFiles.KEPT_DAYS).toMillis()

    /**
     * Describes the economy in the time until [now].
     *
     * @param bots Every bot of the world.
     */
    @Synchronized
    fun snapshot(span: HistorySpan, now: Instant, bots: List<IndexedBot>): EconomySnapshot {
        val start = now.toEpochMilli() - Duration.ofHours(span.hours.toLong()).toMillis()
        val recent = trades.filter { it.time >= start }
        val movers = movers(start)
        return EconomySnapshot(now, span.hours, prices.firstOrNull()?.let { Instant.ofEpochMilli(maxOf(start, it.time)) },
            risen = ImmutableList.copyOf(movers.filter { it.price > it.before }.take(MOST_MOVERS)),
            fallen = ImmutableList.copyOf(movers.filter { it.price < it.before }.take(MOST_MOVERS)),
            trades = recent.size,
            traded = ImmutableList.copyOf(traded(recent)),
            latest = ImmutableList.copyOf(recent.takeLast(LATEST_TRADES).asReversed().map(::describe)),
            coins = ImmutableList.copyOf(prices.filter { it.time >= start }.map {
                CoinsSnapshot(Instant.ofEpochMilli(it.time), it.coins, it.wealth)
            }),
            spread = WealthSpread.of(bots))
    }

    /**
     * Every item whose price changed since [start], with the largest change first. A price that doubled changed as much
     * as one that was halved.
     */
    private fun movers(start: Long): List<MoverSnapshot> {
        val before = HashMap<Int, Long>()
        val series = HashMap<Int, ArrayList<PricePoint>>()
        for (sample in prices) {
            for ((id, price) in sample.prices) {
                if (sample.time < start) {
                    before[id] = price
                } else if (before.putIfAbsent(id, price) != price || id in series) {
                    val points = series.getOrPut(id) { ArrayList() }
                    if (points.lastOrNull()?.price != price) points += PricePoint(Instant.ofEpochMilli(sample.time), price)
                }
            }
        }
        return series.mapNotNull { (id, points) ->
            val old = before.getValue(id)
            val price = known.getValue(id)
            if (minOf(old, price) < LEAST_PRICE || old == price) null
            else MoverSnapshot(id, nameOf(id), old, price, ImmutableList.copyOf(points))
        }.sortedWith(compareByDescending<MoverSnapshot> { abs(Math.log(it.price.toDouble() / it.before)) }
            .thenBy { it.name })
    }

    private fun traded(trades: List<TradeSample>): List<TradedSnapshot> {
        class Sum(var trades: Int = 0, var amount: Long = 0, var value: Long = 0)
        val sums = HashMap<Int, Sum>()
        for (trade in trades) {
            val seen = HashSet<Int>()
            for (item in trade.first + trade.second) {
                if (item.id == BotIndex.COINS) continue
                val sum = sums.getOrPut(item.id) { Sum() }
                if (seen.add(item.id)) sum.trades++
                sum.amount += item.amount
                sum.value += item.value
            }
        }
        return sums.map { (id, sum) -> TradedSnapshot(id, nameOf(id), sum.trades, sum.amount, sum.value) }
            .sortedWith(compareByDescending<TradedSnapshot> { it.trades }.thenByDescending { it.value }.thenBy { it.name })
            .take(MOST_TRADED)
    }

    private fun describe(trade: TradeSample): TradeSnapshot {
        fun side(items: List<TradedStack>) = ImmutableList.copyOf(items.map {
            StackSnapshot(it.id, nameOf(it.id), it.amount, it.value)
        })
        return TradeSnapshot(Instant.ofEpochMilli(trade.time), trade.trader, trade.partner, side(trade.first),
            side(trade.second))
    }
}

/**
 * Passes the trades of bots on to whoever keeps them. Trades between two real players are nobody's business, and a real
 * player who trades with a bot is not named. Game thread only.
 *
 * @author cbartram
 */
object TradeNews {

    private val logger = LogManager.getLogger(TradeNews::class.java)

    private var history: EconomyHistory? = null

    private var worker: Executor? = null

    /**
     * Sends every later trade to a history.
     *
     * @param worker Runs what may wait for the disk.
     */
    internal fun follow(history: EconomyHistory, worker: Executor) {
        this.history = history
        this.worker = worker
    }

    /**
     * Records a trade that was completed. Never throws, because the trade goes on after it.
     *
     * @param received What [plr] got from [other].
     * @param given What [plr] gave.
     */
    fun traded(plr: Player, other: Player, received: Iterable<Item?>, given: Iterable<Item?>) {
        try {
            record(plr, other, received, given)
        } catch (e: Exception) {
            logger.warn("A trade is missing on the bot dashboard.", e)
        }
    }

    private fun record(plr: Player, other: Player, received: Iterable<Item?>, given: Iterable<Item?>) {
        val history = history ?: return
        val trader = if (plr.isRealBot()) plr else other
        if (!trader.isRealBot()) return
        val partner = if (trader === plr) other else plr
        val (gave, got) = if (trader === plr) given to received else received to given
        val economy = plr.world.economy
        fun stacks(items: Iterable<Item?>) = items.filterNotNull()
            .groupBy { it.itemDef.unnotedId.orElse(it.id) }
            .map { (id, stacks) -> stacks.sumOf { it.amount.toLong() }.let { TradedStack(id, it, it * economy.peekPrice(id)) } }
        val trade = TradeSample(System.currentTimeMillis(), trader.username,
            partner.username.takeIf { partner.isRealBot() }, stacks(gave), stacks(got))
        if (trade.first.isNotEmpty() || trade.second.isNotEmpty()) worker?.execute { history.traded(trade) }
    }
}

/**
 * The prices that changed since the sample before, as they are written to the disk.
 *
 * @property time When it was taken, in epoch milliseconds.
 * @property coins How many coins all bots together had.
 * @property wealth What everything that bots own was worth.
 * @property prices The new price of each item, by its id.
 * @author cbartram
 */
internal class PriceSample(val time: Long, val coins: Long, val wealth: Long, val prices: Map<Int, Long>)

/**
 * A trade as it is written to the disk.
 *
 * @property time When it was completed, in epoch milliseconds.
 * @property trader The bot that traded.
 * @property partner The other bot, or `null` for a real player.
 * @property first What [trader] gave.
 * @property second What [trader] got.
 * @author cbartram
 */
internal class TradeSample(val time: Long,
                           val trader: String,
                           val partner: String?,
                           val first: List<TradedStack>,
                           val second: List<TradedStack>)

/**
 * Items of one kind in a [TradeSample], with bank notes counted as the item itself.
 *
 * @property value What they were worth when they were traded.
 * @author cbartram
 */
internal class TradedStack(val id: Int, val amount: Long, val value: Long)

/**
 * The economy of the bots in the last day or week. Immutable, so any thread may read it.
 *
 * As JSON, where times are in epoch milliseconds and a property that is `null` is left out:
 * ```
 * {"time": 1797612479645, "hours": 24, "pricesSince": 1797609860000,
 *  "risen": [{"id": 453, "name": "Coal", "before": 150, "price": 180,
 *             "points": [{"time": 1797609860000, "price": 150}, {"time": 1797611879645, "price": 180}]}],
 *  "fallen": [], "trades": 1,
 *  "traded": [{"id": 453, "name": "Coal", "trades": 1, "amount": 100, "value": 18000}],
 *  "latest": [{"time": 1797612470000, "trader": "brad_nomad", "partner": "zoe_kid",
 *              "gave": [{"id": 453, "name": "Coal", "amount": 100, "value": 18000}],
 *              "got": [{"id": 995, "name": "Coins", "amount": 17500, "value": 17500}]}],
 *  "coins": [{"time": 1797609860000, "coins": 41000000, "wealth": 97000000}],
 *  "spread": {"bots": 1349, "total": 97000000, "median": 21000, "richestShare": 0.61,
 *             "bands": [{"from": 0, "bots": 210}]}}
 * ```
 *
 * @property hours How far back it goes.
 * @property pricesSince From when on prices are known in this time, or `null` before the first sample.
 * @property risen The items whose price rose the most, by its ratio.
 * @property fallen The items whose price fell the most, by its ratio.
 * @property trades How many trades bots completed.
 * @property traded The items in the most trades, without coins.
 * @property latest The last trades, with the newest first.
 * @property coins How many coins there were, about once an hour and with the oldest first.
 * @author cbartram
 */
data class EconomySnapshot(val time: Instant,
                           val hours: Int,
                           val pricesSince: Instant?,
                           val risen: List<MoverSnapshot>,
                           val fallen: List<MoverSnapshot>,
                           val trades: Int,
                           val traded: List<TradedSnapshot>,
                           val latest: List<TradeSnapshot>,
                           val coins: List<CoinsSnapshot>,
                           val spread: WealthSpread)

/**
 * An item whose price changed.
 *
 * @property before Its price at the start of the time.
 * @property price Its price now.
 * @property points Each new price with the time it was first seen, with the oldest first.
 * @author cbartram
 */
data class MoverSnapshot(val id: Int, val name: String, val before: Long, val price: Long, val points: List<PricePoint>)

/**
 * A price from a time on.
 *
 * @author cbartram
 */
data class PricePoint(val time: Instant, val price: Long)

/**
 * An item that bots trade.
 *
 * @property trades How many trades it was in.
 * @property amount How many of it changed hands.
 * @property value What those were worth.
 * @author cbartram
 */
data class TradedSnapshot(val id: Int, val name: String, val trades: Int, val amount: Long, val value: Long)

/**
 * One trade of a bot.
 *
 * @property partner The other bot, or `null` for a real player.
 * @author cbartram
 */
data class TradeSnapshot(val time: Instant,
                         val trader: String,
                         val partner: String?,
                         val gave: List<StackSnapshot>,
                         val got: List<StackSnapshot>)

/**
 * Items of one kind in a trade.
 *
 * @author cbartram
 */
data class StackSnapshot(val id: Int, val name: String, val amount: Long, val value: Long)

/**
 * How much all bots together had at one time.
 *
 * @author cbartram
 */
data class CoinsSnapshot(val time: Instant, val coins: Long, val wealth: Long)

/**
 * How the wealth of the world is spread over its bots.
 *
 * @property total What all bots together own is worth.
 * @property median What the bot in the middle is worth.
 * @property richestShare The part of the [total] that the richest tenth of the bots has, from 0.0 to 1.0.
 * @property bands How many bots there are from each amount up to the next.
 * @author cbartram
 */
data class WealthSpread(val bots: Int,
                        val total: Long,
                        val median: Long,
                        val richestShare: Double,
                        val bands: List<WealthBand>) {
    companion object {
        fun of(bots: List<IndexedBot>): WealthSpread {
            val wealth = bots.map { it.wealth }.sorted()
            val total = wealth.sum()
            val richest = wealth.takeLast((wealth.size + 9) / 10).sum()
            val counts = wealth.groupingBy { worth -> EconomyHistory.WEALTH_BANDS.indexOfLast { it <= worth } }.eachCount()
            return WealthSpread(wealth.size, total, if (wealth.isEmpty()) 0 else wealth[wealth.size / 2],
                if (total == 0L) 0.0 else rounded(richest.toDouble() / total),
                ImmutableList.copyOf(EconomyHistory.WEALTH_BANDS.mapIndexed { band, from ->
                    WealthBand(from, counts[band] ?: 0)
                }))
        }
    }
}

/**
 * How many bots are worth at least [from] and less than the next band.
 *
 * @author cbartram
 */
data class WealthBand(val from: Long, val bots: Int)
