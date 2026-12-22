package engine.bot.dashboard

import api.bot.isRealBot
import engine.bot.gear.BotItemTracker.Companion.itemOwnershipRevision
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import io.luna.game.persistence.PlayerData
import io.luna.game.task.Task
import org.apache.logging.log4j.LogManager
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Supplier

/**
 * What the bot dashboard tells about the world beyond the bots that are online now: every bot with its levels, who knows
 * whom, how the last days went, what goes wrong, and the economy.
 *
 * It follows the world from [start] to [close], also while nobody looks. The game thread only copies what is needed. The
 * rest happens on a thread of its own, which is also the one that writes the history. Every other method is safe to
 * call from any thread, and callbacks on a future run on that thread or the game thread unless they name an executor.
 *
 * @param world The world whose bots are shown.
 * @param game Runs work on the game thread.
 * @param server Describes the server as a whole.
 * @param folder The folder for the history.
 * @param index Every bot of [world].
 * @param news What happened to the bots of [world].
 * @param worker Runs what may take a while, one task at a time. It is shut down with this.
 * @author cbartram
 */
class BotInsights @JvmOverloads constructor(private val world: World,
                                             private val game: GameService,
                                             private val server: Supplier<ServerSnapshot>,
                                             folder: Path = FOLDER,
                                             private val clock: Clock = Clock.systemUTC(),
                                             private val index: BotIndex = BotIndex.live,
                                             private val news: BotNews = BotNews.live,
                                             private val worker: ExecutorService = newWorker()) : AutoCloseable {

    companion object {
        private val logger = LogManager.getLogger(BotInsights::class.java)

        /**
         * Where the history is kept, which is on the volume of a container.
         */
        private val FOLDER = Path.of("data", "dashboard", "history")

        /**
         * How many ticks pass between two looks at the bots, which is 6 seconds.
         */
        const val LOOK_TICKS = 10

        /**
         * How many looks pass between two samples of the history, which is a minute.
         */
        const val SAMPLE_LOOKS = 10

        /**
         * How many samples pass between two looks at the prices, which is about as often as they change.
         */
        const val PRICE_SAMPLES = 10

        private const val CLOSE_TIMEOUT_SECONDS = 5L

        private fun newWorker(): ExecutorService =
            Executors.newSingleThreadExecutor { Thread(it, "BotInsights").apply { isDaemon = true } }
    }

    private val history = WorldHistory(folder)

    private val economy = EconomyHistory(folder)

    private val health = BotHealth(clock.instant())

    /**
     * The experience of each bot at the last sample. Game thread only.
     */
    private var experience: Map<String, Long> = emptyMap()

    private var sampledAt: Instant = clock.instant()

    private var deaths = 0

    private var kills = 0

    private var bosses = 0

    /**
     * The feelings at the last look at the prices. Counting them takes a copy of every bot, so it is done with those.
     */
    @Volatile
    private var social = SocialCounts.NONE

    private var looks = 0

    private var samples = 0

    /**
     * Whether a look has failed, so that it is logged once.
     */
    private var failed = false

    private val follow = object : Task(false, LOOK_TICKS) {
        override fun execute() {
            try {
                look()
            } catch (e: Exception) {
                if (!failed) logger.warn("The bot dashboard could not follow the bots.", e)
                failed = true
            }
        }
    }

    /**
     * Reads the history and the saves, and begins to follow the bots. Game thread only.
     */
    fun start() {
        worker.execute {
            history.load(clock.instant())
            economy.load(clock.instant())
        }
        deaths = news.count(BotNewsKind.DEATH)
        kills = news.count(BotNewsKind.KILL)
        bosses = news.count(BotNewsKind.BOSS)
        TradeNews.follow(economy, worker)
        world.schedule(follow)
        // The first prices are only complete with the wealth of those that are offline.
        index.readSaves(world, game).thenRun { game.sync(Runnable { price() }) }
    }

    /**
     * Every bot of the world with its levels.
     */
    fun population(): CompletableFuture<PopulationSnapshot> =
        bots().thenApplyAsync({ PopulationSnapshot.of(it, clock.instant()) }, worker)

    /**
     * Who knows whom.
     */
    fun social(): CompletableFuture<SocialSnapshot> =
        bots().thenApplyAsync({ SocialSnapshot.of(it, clock.instant()) }, worker)

    /**
     * How many bots have the levels for each boss.
     */
    fun bossReadiness(): CompletableFuture<BossReadinessSnapshot> =
        bots().thenApplyAsync({ BossReadinessSnapshot.of(it, clock.instant()) }, worker)

    /**
     * How the last days went.
     *
     * @param hours `24` or `168`. Anything else is a day.
     */
    fun history(hours: String?): CompletableFuture<HistorySnapshot> =
        CompletableFuture.supplyAsync({ history.snapshot(HistorySpan.of(hours), clock.instant()) }, worker)

    /**
     * What goes wrong with the bots.
     */
    fun health(): CompletableFuture<HealthSnapshot> =
        CompletableFuture.supplyAsync({ health.snapshot(clock.instant()) }, worker)

    /**
     * Prices, trades and wealth.
     *
     * @param hours As for [history].
     */
    fun economy(hours: String?): CompletableFuture<EconomySnapshot> =
        bots().thenApplyAsync({ economy.snapshot(HistorySpan.of(hours), clock.instant(), it) }, worker)

    /**
     * Every item with a price.
     *
     * @param hours As for [history].
     */
    fun items(hours: String?): CompletableFuture<ItemListSnapshot> =
        CompletableFuture.supplyAsync({ economy.items(HistorySpan.of(hours), clock.instant()) }, worker)

    /**
     * What one item costs and how much of it was traded.
     *
     * @param id The id of the item. Any text will do.
     * @param hours As for [history].
     * @return Nothing if no price of such an item is known.
     */
    fun item(id: String, hours: String?): CompletableFuture<Optional<MarketItemSnapshot>> = CompletableFuture.supplyAsync({
        Optional.ofNullable(id.toIntOrNull()?.let {
            economy.item(it, HistorySpan.of(hours), clock.instant()) { item -> world.economy.peekPrice(item) }
        })
    }, worker)

    /**
     * Reads a bot that is offline from its save.
     *
     * @return What the save says, or nothing if there is no bot of exactly that name.
     */
    @JvmOverloads
    fun saved(username: String, read: (String) -> PlayerData? = world.persistenceService::loadSavedPlayer):
        CompletableFuture<Optional<BotDetailSnapshot>> = CompletableFuture.supplyAsync({
        if (username !in world.bots.savedNames) Optional.empty()
        else Optional.ofNullable(read(username)).map { BotDetailSnapshot.of(username, it, world.economy) }
    }, worker)

    private fun bots(): CompletableFuture<List<IndexedBot>> = game.sync(Supplier { index.all(world) })

    /**
     * Copies how every bot is, and hands it to the [worker].
     */
    private fun look() {
        val now = clock.instant()
        val experience = HashMap<String, Long>()
        val activities = HashMap<String, Int>()
        val seen = ArrayList<BotLook>()
        for (player in world.players) {
            if (!player.isRealBot()) continue
            val gained = player.skills.sumOf { it.experience.toLong() }
            val look = lookAt(player, gained)
            experience[player.username] = gained
            look.activity?.let { activities.merge(it, 1, Int::plus) }
            seen += look
        }
        worker.execute { health.look(seen, now) }
        if (++looks % SAMPLE_LOOKS == 0) sample(now, experience, activities)
    }

    private fun lookAt(bot: Bot, experience: Long) = BotLook(
        username = bot.username,
        activity = bot.memory.diary.openActivity(),
        script = bot.scriptStack.current()?.let { scriptName(it) },
        position = bot.position,
        progress = experience * 31 + bot.itemOwnershipRevision,
        log = bot.logManager)

    private fun sample(now: Instant, current: Map<String, Long>, activities: Map<String, Int>) {
        val world = server.get()
        // A bot that has just logged in has gained nothing that is known of.
        val gained = current.entries.sumOf { (bot, total) -> maxOf(0, total - (experience[bot] ?: total)) }
        val (died, killed, slain) = listOf(BotNewsKind.DEATH, BotNewsKind.KILL, BotNewsKind.BOSS).map(news::count)
        val sample = HistorySample(now.toEpochMilli(), world.onlineSince.toEpochMilli(),
            Duration.between(sampledAt, now).toSeconds().toInt(), world.bots, world.botTarget, world.players, activities,
            gained, died - deaths, killed - kills, slain - bosses, social.ties, social.grudges, social.friendships)
        experience = current
        sampledAt = now
        deaths = died
        kills = killed
        bosses = slain
        worker.execute { history.add(sample) }
        if (++samples % PRICE_SAMPLES == 0) price()
    }

    private fun price() {
        val now = clock.instant()
        val bots = index.all(world)
        val economy = world.economy
        worker.execute {
            social = SocialCounts.of(bots)
            this.economy.priced(now, economy.prices.mapValues { it.value.price.toLong() }, bots.sumOf { it.coins },
                bots.sumOf { it.wealth })
        }
    }

    /**
     * Stops following the bots, and waits for what is still to be written.
     */
    override fun close() {
        follow.cancel()
        worker.shutdown()
        worker.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }
}
