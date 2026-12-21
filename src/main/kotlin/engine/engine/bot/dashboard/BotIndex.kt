package engine.bot.dashboard

import api.bot.isRealBot
import com.google.common.collect.ImmutableList
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.persistence.PlayerData
import org.apache.logging.log4j.LogManager
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.function.Supplier

/**
 * What the bot dashboard knows about every bot of the world, those that are offline included.
 *
 * It is read from the saves once. A bot that is online is [recorded][record] when it logs out and whenever somebody asks
 * for [all]. Event bots are left out. They are never saved, and their names come back with every event. Game thread
 * only, except for [readSaves].
 *
 * @author cbartram
 */
class BotIndex {

    companion object {
        private val logger = LogManager.getLogger(BotIndex::class.java)

        /**
         * The index of the running world.
         */
        val live = BotIndex()

        /**
         * The item id of coins.
         */
        internal const val COINS = 995

        /**
         * How many ticks an answer of [all] lasts, so that several pages share the work.
         */
        const val LASTS_TICKS = 10

        /**
         * Runs the one long read of the saves on a thread of its own, so that no save or login waits behind it.
         */
        private val reader = Executor { Thread(it, "BotIndexReader").apply { isDaemon = true }.start() }
    }

    private val bots = HashMap<String, IndexedBot>()

    /**
     * What [all] returned last, and the tick it was built on.
     */
    private var latest: List<IndexedBot>? = null

    private var latestTick = 0L

    /**
     * Takes in how a bot is now.
     */
    fun record(bot: Bot) {
        if (bot.isRealBot() && !bot.isTemporary) bots[bot.username] = IndexedBot.of(bot)
    }

    /**
     * Copies every bot, with the ones that are online as they are now or were a few seconds ago.
     */
    fun all(world: World): List<IndexedBot> {
        val now = world.currentTick
        latest?.let { if (now - latestTick in 0 until LASTS_TICKS) return it }
        val online = HashSet<String>()
        for (player in world.players) {
            if (!player.isRealBot() || player.isTemporary) continue
            try {
                record(player)
                online += player.username
            } catch (e: Exception) {
                logger.warn("{} could not be read for the bot dashboard.", player.username, e)
            }
        }
        latestTick = now
        return ImmutableList.copyOf(bots.values.map { it.copy(online = it.username in online) }
            .sortedBy { it.username }).also { latest = it }
    }

    /**
     * Adds every saved bot, and its boss kills to a board. That takes a moment in a large world. Safe to call from any
     * thread.
     *
     * @param read Reads the save of a bot by its username, or returns `null` if there is none.
     * @return Done once the bots are in the index and their kills are on the board.
     */
    @JvmOverloads
    fun readSaves(world: World, game: GameService, bosses: BossKillBoard = BossKillBoard.live,
                  read: (String) -> PlayerData? = world.persistenceService::loadSavedPlayer): CompletableFuture<Void?> =
        CompletableFuture.supplyAsync({ world.bots.savedNames.mapNotNull { saved(it, world, read) } }, reader)
            .thenCompose { saved ->
                game.sync(Supplier<Void?> {
                    saved.forEach { (bot, kills) ->
                        // Whoever was recorded meanwhile has been online since the save was written.
                        bots.putIfAbsent(bot.username, bot)
                        bosses.recordSaved(bot.username, kills)
                    }
                    latest = null
                    null
                })
            }.whenComplete { _, error ->
                if (error != null) logger.warn("The saved bots are missing on the bot dashboard.", error)
            }

    /**
     * Reads one save. One that cannot be read is logged and left out, so it never hides the others.
     */
    private fun saved(username: String, world: World,
                      read: (String) -> PlayerData?): Pair<IndexedBot, Map<String, Long>>? = try {
        read(username)?.let { data ->
            val memory = savedMemory(data)
            IndexedBot.of(username, data, memory, world) to memory.self.bossKills()
        }
    } catch (e: Exception) {
        logger.warn("The save of {} could not be read for the bot dashboard.", username, e)
        null
    }
}

/**
 * One bot in the [BotIndex]. Immutable, so any thread may read it.
 *
 * @property personality The name of the personality template the bot was made from.
 * @property levels The level of each skill by its id, without boosts or drains.
 * @property wealth What its items were worth when it was recorded, coins included.
 * @property coins How many coins it has.
 * @property ties How it feels about the people it knows.
 * @property seen When it was last online, or `null` if the save does not say.
 * @property online Whether it is online now.
 * @author cbartram
 */
data class IndexedBot(val username: String,
                      val personality: String,
                      val combatLevel: Int,
                      val levels: List<Int>,
                      val wealth: Long,
                      val coins: Long,
                      val ties: List<BotTie>,
                      val seen: Instant?,
                      val online: Boolean = false) {
    companion object {

        /**
         * Copies a bot that is online. Game thread only.
         */
        internal fun of(bot: Bot): IndexedBot {
            val items = bot.itemTracker.entrySet()
            val economy = bot.world.economy
            return IndexedBot(
                username = bot.username,
                personality = bot.personality.type.name,
                combatLevel = bot.combatLevel,
                levels = ImmutableList.copyOf(bot.skills.map { it.staticLevel }),
                wealth = items.sumOf { economy.peekPrice(it.element) * it.count },
                coins = bot.itemTracker.count(BotIndex.COINS).toLong(),
                ties = BotTie.of(bot.memory.people),
                seen = Instant.now())
        }

        /**
         * Copies a bot from its save. Safe to call from any thread.
         */
        internal fun of(username: String, data: PlayerData, memory: BotMemory, world: World): IndexedBot {
            val skills = savedSkills(data)
            val items = listOf(data.inventory, data.equipment, data.bank).flatMap { it ?: emptyList() }
            return IndexedBot(
                username = username,
                personality = savedPersonality(data).type.name,
                combatLevel = skills.combatLevel,
                levels = ImmutableList.copyOf(skills.map { it.staticLevel }),
                wealth = items.sumOf { world.economy.peekPrice(it.id) * it.amount },
                coins = items.filter { it.id == BotIndex.COINS }.sumOf { it.amount.toLong() },
                ties = BotTie.of(memory.people),
                seen = data.logoutTime)
        }
    }
}

/**
 * How a bot feels about one person, who can be a bot or a real player.
 *
 * @property name Their username.
 * @property grudge The grudge it bears them, from 0.0 to 1.0.
 * @property liking How much it likes them, from 0.0 to 1.0.
 * @property last The last thing that happened between them, as a `BotPeopleMemory.Event`, or `null`.
 * @author cbartram
 */
data class BotTie(val name: String, val grudge: Double, val liking: Double, val last: String?) {
    companion object {

        /**
         * Copies everybody that a bot still feels something about.
         */
        internal fun of(people: BotPeopleMemory): List<BotTie> =
            ImmutableList.copyOf(people.known().filter { it.grudge > 0.0 || it.liking > 0.0 }.map {
                BotTie(it.name, rounded(it.grudge), rounded(it.liking), it.last?.name)
            })
    }
}

/**
 * The skills in a save, for reading only. They belong to nobody, so nothing hears of them.
 */
internal fun savedSkills(data: PlayerData): SkillSet {
    val skills = SkillSet(null).also { it.isFiringEvents = false }
    data.skills.forEachIndexed { id, saved -> skills.getSkill(id).experience = saved.experience }
    return skills
}

/**
 * The memory in a save, as it was when the bot logged out.
 */
internal fun savedMemory(data: PlayerData): BotMemory {
    val online = data.timePlayed?.toMillis() ?: 0L
    val personality = savedPersonality(data)
    val memory = BotMemory({ online }, System::currentTimeMillis, { personality }, { data.skills[it].experience })
    memory.load(data.memory)
    return memory
}

private fun savedPersonality(data: PlayerData): BotPersonality = data.personality ?: BotPersonality.DEFAULT
