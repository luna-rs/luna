package engine.bot.dashboard

import com.google.common.collect.ImmutableList
import io.luna.game.GameService
import io.luna.game.model.World
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.persistence.PlayerData
import org.apache.logging.log4j.LogManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.function.Supplier

/**
 * How often the bots have killed each boss, with the best killers, for the bot dashboard.
 *
 * The counts belong to the memory of each bot, which is saved with it. This is a copy of all of them, so that bots that
 * are offline count as well. It is read from the saves once, and every later kill is [recorded][record]. Counts only go
 * up, so the higher of two is the later one, and it does not matter which of them arrives first.
 *
 * Event bots are left out. They are never saved, and their names come back with every event. Game thread only, except
 * for [readSaves].
 *
 * @author cbartram
 */
class BossKillBoard {

    companion object {
        private val logger = LogManager.getLogger(BossKillBoard::class.java)

        /**
         * The board of the running world.
         */
        val live = BossKillBoard()

        /**
         * How many bots are listed for each boss.
         */
        const val MOST_KILLERS = 5

        /**
         * Runs the one long read of the saves on a thread of its own, so that no save or login waits behind it.
         */
        private val reader = Executor { Thread(it, "BossKillReader").apply { isDaemon = true }.start() }
    }

    /**
     * The kills of each bot by its username, by the name of the boss.
     */
    private val kills = HashMap<String, HashMap<String, Long>>()

    /**
     * What [standings] returned last, or `null` if there were kills since then.
     */
    private var latest: List<BossStanding>? = null

    /**
     * Takes in how often a bot has killed a boss by now.
     */
    fun record(bot: Bot, boss: String, count: Long) {
        if (!bot.isTemporary) put(bot.username, boss, count)
    }

    /**
     * Copies the bosses that have been killed, starting with the one that was killed most often.
     */
    fun standings(): List<BossStanding> = latest ?: ImmutableList.copyOf(kills.map { (boss, byBot) ->
        BossStanding(boss, byBot.values.sum(), byBot.size, ImmutableList.copyOf(byBot.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(MOST_KILLERS).map { BossKiller(it.key, it.value) }))
    }.sortedWith(compareByDescending<BossStanding> { it.kills }.thenBy { it.name })).also { latest = it }

    /**
     * Adds the kills of every saved bot, which takes a moment in a large world. Safe to call from any thread.
     *
     * @param read Reads the save of a bot by its username, or returns `null` if there is none.
     * @return Done once the kills are on the board.
     */
    @JvmOverloads
    fun readSaves(world: World, game: GameService,
                  read: (String) -> PlayerData? = world.persistenceService::loadSavedPlayer): CompletableFuture<Void?> =
        CompletableFuture.supplyAsync({ world.bots.savedNames.associateWith { savedKills(it, read) } }, reader)
            .thenCompose { saved ->
                game.sync(Supplier<Void?> {
                    saved.forEach { (bot, bosses) -> bosses.forEach { (boss, count) -> put(bot, boss, count) } }
                    null
                })
            }.whenComplete { _, error ->
                if (error != null) logger.warn("The boss kills of saved bots are missing on the bot dashboard.", error)
            }

    /**
     * Reads the kills from one save. One that cannot be read is logged and counts as none, so it never hides the others.
     */
    private fun savedKills(username: String, read: (String) -> PlayerData?): Map<String, Long> = try {
        val memory = BotMemory({ 0L }, { 0L }, { BotPersonality.DEFAULT })
        memory.load(read(username)?.memory)
        memory.self.bossKills()
    } catch (e: Exception) {
        logger.warn("The boss kills of {} could not be read.", username, e)
        emptyMap()
    }

    private fun put(username: String, boss: String, count: Long) {
        kills.getOrPut(boss) { HashMap() }.merge(username, count, ::maxOf)
        latest = null
    }
}

/**
 * How one boss has fared against the bots.
 *
 * @property name The name of the boss.
 * @property kills How often bots have killed it in all.
 * @property bots How many bots have killed it.
 * @property best The bots that killed it most often, at most [BossKillBoard.MOST_KILLERS], with the best first.
 * @author cbartram
 */
data class BossStanding(val name: String, val kills: Long, val bots: Int, val best: List<BossKiller>)

/**
 * How often one bot has killed a boss. The bot can be offline.
 *
 * @author cbartram
 */
data class BossKiller(val bot: String, val kills: Long)
